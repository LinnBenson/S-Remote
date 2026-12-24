package io.todu.sremote

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class ComputerStore(context: Context) {
    private val prefs = context.getSharedPreferences("computers-v1", Context.MODE_PRIVATE)
    fun read(): List<Computer> = runCatching {
        val all = JSONArray(prefs.getString("list", "[]"))
        (0 until all.length()).mapNotNull { i -> runCatching { decode(all.getJSONObject(i)) }.getOrNull() }
    }.getOrDefault(emptyList())
    fun save(list: List<Computer>) {
        val a = JSONArray(); list.forEach { a.put(encode(it)) }
        prefs.edit().putString("list", a.toString()).apply()
    }
    private fun encode(c: Computer) = JSONObject().apply {
        put("vnc", c.vnc)
        if (c.vnc) {
            put("vncArea", c.vncArea.name)
            put("vncWheel", c.vncWheel)
            put("vncResize", c.vncResize)
            put("vncLowColor", c.vncLowColor)
            put("vncX", c.vncRegion.x)
            put("vncY", c.vncRegion.y)
            put("vncW", c.vncRegion.width)
            put("vncH", c.vncRegion.height)
        }
        put("symbol", c.symbol.name)
        put("tint", c.tint.name)
        if (!c.vnc && c.remoteScales.isNotEmpty()) {
            put("remoteScales", JSONObject().apply {
                c.remoteScales.forEach { (layout, scale) -> put(layout.name, scale) }
            })
        }
        if (c.zoomByLayout.isNotEmpty()) {
            put("zooms", JSONObject().apply {
                c.zoomByLayout.forEach { (layout, zoom) -> put(layout.name, zoom.toDouble()) }
            })
        }
        if (c.mouseLayouts.isNotEmpty()) {
            put("mouseLayouts", JSONObject().apply {
                c.mouseLayouts.forEach { put(it.name, true) }
            })
        }
        if (c.keyboardModes.isNotEmpty()) {
            put("keyboardModes", JSONObject().apply {
                c.keyboardModes.forEach { (layout, mode) -> put(layout.name, mode.name) }
            })
        }
        if (c.keyboardHeights.isNotEmpty()) {
            put("keyboardHeights", JSONObject().apply {
                c.keyboardHeights.forEach { (layout, height) -> put(layout.name, height.toDouble()) }
            })
        }
        if (c.layoutResolutions.isNotEmpty()) {
            put("layoutResolutions", JSONObject().apply {
                c.layoutResolutions.forEach { (layout, choice) ->
                    put(layout.name, JSONObject().apply {
                        put("automatic", choice == LiveResolution.Automatic)
                        if (choice is LiveResolution.Manual) {
                            put("width", choice.width)
                            put("height", choice.height)
                            choice.ratio?.let {
                                put("ratioWidth", it.width)
                                put("ratioHeight", it.height)
                            }
                        }
                    })
                }
            })
        }
        put("adaptiveFill", c.adaptiveFill.name)
        put("id", c.id); put("name",c.name); put("host",c.host); put("port",c.port); put("username",c.username)
        put("width",c.width); put("height",c.height); put("customResolution",c.customResolution);put("frameRefresh",c.frameRefresh.name)
        c.ratioLock?.let { put("ratioWidth",it.width);put("ratioHeight",it.height) }
         put("depth",c.colorDepth); put("encoder",c.encoder.name)
        put("clipboard",c.clipboard.name); put("audio",c.audio.name); put("mic",c.mic); put("network",c.network.name)
        put("cache",c.bitmapCache); put("effects",c.effects); put("zoom",c.initialZoom.toDouble()); c.keyboardFraction?.let{put("keyboardFraction",it.toDouble())}; put("keyboardFn",c.keyboardFn)
    }
    private fun decode(o: JSONObject) = Computer(
        vnc = o.optBoolean("vnc"),
        vncArea = VncArea.entries.firstOrNull { it.name == o.optString("vncArea") } ?: VncArea.FIRST,
        vncRegion = VncRegion(o.optInt("vncX"), o.optInt("vncY"), o.optInt("vncW", 1920), o.optInt("vncH", 1080)),
        vncWheel = o.optInt("vncWheel", 3).coerceIn(1, 8),
        vncResize = o.optBoolean("vncResize"),
        vncLowColor = o.optBoolean("vncLowColor"),
        id=o.getString("id"), name=o.optString("name"), host=o.optString("host"), port=o.optInt("port",3389), username=o.optString("username"),
        width=o.takeUnless { it.isNull("width") }?.getInt("width"), height=o.takeUnless { it.isNull("height") }?.getInt("height"),
        colorDepth=o.takeUnless { it.isNull("depth") }?.getInt("depth"), encoder=Encoder.valueOf(o.optString("encoder","AUTO")),
        clipboard=ClipboardMode.valueOf(o.optString("clipboard","OFF")), audio=AudioMode.valueOf(o.optString("audio","OFF")),
        mic=o.optBoolean("mic"), network=Network.valueOf(o.optString("network","AUTO")), bitmapCache=o.optBoolean("cache",true),
        effects=o.optBoolean("effects"), initialZoom=o.optDouble("zoom",1.0).toFloat().coerceIn(localZoomRange),
        symbol = ComputerSymbol.entries.firstOrNull { it.name == o.optString("symbol") } ?: ComputerSymbol.DESKTOP,
        tint = ComputerTint.entries.firstOrNull { it.name == o.optString("tint") } ?: ComputerTint.BLUE,
        remoteScales = buildMap {
            val scales = o.optJSONObject("remoteScales") ?: return@buildMap
            for (layout in KeyboardViewport.entries) {
                val scale = scales.optInt(layout.name)
                if (scale in remoteScaleLevels) put(layout, scale)
            }
        },
        zoomByLayout = buildMap {
            val zooms = o.optJSONObject("zooms") ?: return@buildMap
            for (layout in KeyboardViewport.entries) {
                val value = zooms.optDouble(layout.name).toFloat()
                if (value in localZoomRange) put(layout, value)
            }
        },
        mouseLayouts = buildSet {
            val modes = o.optJSONObject("mouseLayouts") ?: return@buildSet
            for (layout in KeyboardViewport.entries) {
                if (modes.optBoolean(layout.name)) add(layout)
            }
        },
        keyboardModes = buildMap {
            val modes = o.optJSONObject("keyboardModes")
            val collapsed = o.optJSONObject("collapsedLayouts")
            for (layout in KeyboardViewport.entries) {
                val saved = modes?.optString(layout.name)
                val mode = KeyboardMode.entries.firstOrNull { it.name == saved }
                if (mode != null) put(layout, mode)
                else if (collapsed?.optBoolean(layout.name) == true) put(layout, KeyboardMode.HIDDEN)
            }
        },
        keyboardHeights = buildMap {
            val heights = o.optJSONObject("keyboardHeights") ?: return@buildMap
            for (layout in KeyboardViewport.entries) {
                val height = heights.optDouble(layout.name).toFloat()
                if (height in keyboardHeightRange) put(layout, height)
            }
        },
        keyboardFraction=o.optDouble("keyboardFraction").toFloat().takeIf{it.isFinite() && it in .26f.. .66f},
        layoutResolutions = readLayoutResolutions(o),
        customResolution=o.optBoolean("customResolution"),
        ratioLock=runCatching { ResolutionRatio(o.getInt("ratioWidth"),o.getInt("ratioHeight")) }.getOrNull(),
        frameRefresh=runCatching { FrameRefresh.valueOf(o.optString("frameRefresh")) }.getOrDefault(FrameRefresh.REALTIME),
        adaptiveFill = AdaptiveFill.entries.firstOrNull { it.name == o.optString("adaptiveFill") }
            ?: AdaptiveFill.OFF,
        keyboardFn=o.optBoolean("keyboardFn",false)
    )

    // 未保存的布局跟随配置，明确选择的自动模式则覆盖手动默认值。
    private fun readLayoutResolutions(o: JSONObject) = buildMap<KeyboardViewport, LiveResolution> {
        val sizes = o.optJSONObject("layoutResolutions") ?: return@buildMap
        val fill = AdaptiveFill.entries.firstOrNull { it.name == o.optString("adaptiveFill") } ?: AdaptiveFill.OFF
        for (layout in KeyboardViewport.entries) {
            val size = sizes.optJSONObject(layout.name) ?: continue
            if (size.optBoolean("automatic")) {
                put(layout, LiveResolution.Automatic)
                continue
            }
            val width = size.optInt("width")
            val height = size.optInt("height")
            if (manualSizeError(width, height, fill) != null) continue
            val ratio = if (size.has("ratioWidth")) runCatching {
                ResolutionRatio(size.getInt("ratioWidth"), size.getInt("ratioHeight"))
            }.getOrNull() else null
            put(layout, LiveResolution.Manual(width, height, ratio))
        }
    }
}
