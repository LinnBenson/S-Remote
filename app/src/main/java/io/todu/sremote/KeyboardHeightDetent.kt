package io.todu.sremote

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

internal val keyboardHeightRange=.26f.. .66f

/** 原始缩放下，计算让视口与远端宽高比一致的键盘高度。 */
internal fun fitKeyboardHeightPx(
    viewportWidth:Int,totalHeight:Int,dividerHeight:Int,remote:Pair<Int,Int>?,zoom:Float,automatic:Boolean
):Float? {
    val (w,h)=remote ?: return null
    if(automatic || abs(zoom-1f)>.001f || viewportWidth<=0 || totalHeight<=0 || w<=0 || h<=0)return null
    val fittedHeight=(viewportWidth.toDouble()*h/w).roundToInt()
    val keyboard=(totalHeight-dividerHeight-fittedHeight).toFloat()
    return keyboard.takeIf{it/totalHeight in keyboardHeightRange}
}

/** 拖动分界线时在适配高度附近吸附，脱离后只应用超出阈值的位移。 */
internal class KeyboardHeightDrag(initialPx:Float,private val bounds:ClosedFloatingPointRange<Float>,
    private val capturePx:Float, private val holdPx:Float) {
    data class Result(val heightPx:Float,val tick:Boolean=false)
    private var position=initialPx.coerceIn(bounds)
    private var target:Float?=null
    private var latched=false
    private var pull=0f
    private var departedSide=0f

    fun move(deltaPx:Float,fit:Float?):Result{
        if(target!=fit){
            target=fit
            latched=fit!=null && abs(position-fit)<.5f
            pull=0f
            departedSide=0f
        }
        if(fit==null){
            position=(position+deltaPx).coerceIn(bounds)
            return Result(position)
        }
        if(latched){
            pull+=deltaPx
            if(abs(pull)<=holdPx){position=fit;return Result(fit)}
            departedSide=sign(pull)
            position=(fit+pull-departedSide*holdPx).coerceIn(bounds)
            latched=false
            return Result(position)
        }
        val previous=position
        position=(position+deltaPx).coerceIn(bounds)
        if(departedSide!=0f){
            // 离开吸附区后，下一帧不能立即吸回。
            if((position-fit)*departedSide>0f) {
                if(abs(position-fit)>capturePx)departedSide=0f
                return Result(position)
            }
            departedSide=0f
        }
        val crossed=(previous-fit)*(position-fit)<=0f
        if(deltaPx!=0f && (crossed||abs(position-fit)<=capturePx)){
            latched=true
            pull=0f
            position=fit
            return Result(fit,tick=true)
        }
        return Result(position)
    }
}
