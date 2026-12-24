'use strict'
// 仅拦截页面缩放，触控板继续使用 Pointer Events 处理双指滚动。
document.addEventListener('gesturestart', e => e.preventDefault(), {passive:false})
document.addEventListener('wheel', e => {
  if (e.ctrlKey || e.metaKey) e.preventDefault()
}, {passive:false})
document.addEventListener('keydown', e => {
  if (!(e.ctrlKey || e.metaKey) || e.altKey || e.isComposing) return
  if (['+', '=', '-', '0'].includes(e.key) ||
      ['NumpadAdd', 'NumpadSubtract', 'Digit0', 'Numpad0'].includes(e.code)) {
    e.preventDefault()
  }
})

const el = id => document.getElementById(id)
const deck = el('deck'), login = el('login'), editor = el('editor')
const statusText = text => { el('status').textContent = text }
let voicePress = null, voiceState = 'idle'
const contacts = new Map(), moves = new Map()
let socket, ticket, retry, beat, moveTimer, generation = 0, caps = false, size = ''
let keys = [], ready = false, retries = 0, lastReply = 0
// 路径与应用内的键帽图标一致，按当前字号缩放。
const icons = {
  "deck_mic": ["17","1.1","M8.5 1.41667C9.67361 1.41667 10.625 2.36806 10.625 3.54167V7.79167C10.625 8.96527 9.67361 9.91667 8.5 9.91667C7.32639 9.91667 6.375 8.96527 6.375 7.79167V3.54167C6.375 2.36806 7.32639 1.41667 8.5 1.41667Z M3.54167 7.08333V8.5C3.54167 9.81503 4.06406 11.0762 4.99393 12.0061C5.9238 12.9359 7.18497 13.4583 8.5 13.4583M8.5 13.4583C9.81503 13.4583 11.0762 12.9359 12.0061 12.0061C12.9359 11.0762 13.4583 9.81503 13.4583 8.5V7.08333M8.5 13.4583V15.5833"],
  "delete": [
    "24",
    "1.6",
    "M10 5.5H19A2 2 0 0 1 21 7.5V16.5A2 2 0 0 1 19 18.5H10Q9 18.5 8.35 17.8L3.1 12.45A.65 .65 0 0 1 3.1 11.55L8.35 6.2Q9 5.5 10 5.5Z M11.7 9.6L16.5 14.4M16.5 9.6L11.7 14.4"
  ],
  "capslock": [
    "24",
    "1.8",
    "M4,12L12,4L20,12H16V16H8V12Z M8,20H16"
  ],
  "cornerdownleft": [
    "15",
    "1",
    "M5.625 12.5L2.5 9.375L5.625 6.25M2.5 9.375H10C10.663 9.375 11.2989 9.11161 11.7678 8.64277C12.2366 8.17393 12.5 7.53804 12.5 6.875V2.5"
  ],
  "deck_menu": [
    "17",
    "1.13",
    "M14.875 2.83333H9.91667M7.08333 2.83333H2.125M14.875 8.5H8.5M5.66667 8.5H2.125M14.875 14.1667H11.3333M8.5 14.1667H2.125M9.91667 1.41667V4.25M5.66667 7.08333V9.91667M11.3333 12.75V15.5833"
  ],
  "arrowleft": [
    "15",
    "1",
    "M7.5 3.125L3.125 7.5L7.5 11.875M3.125 7.5H11.875"
  ],
  "arrowup": [
    "15",
    "1",
    "M11.875 7.5L7.5 3.125L3.125 7.5M7.5 3.125V11.875"
  ],
  "arrowdown": [
    "15",
    "1",
    "M11.875 7.5L7.5 11.875L3.125 7.5M7.5 11.875V3.125"
  ],
  "arrowright": [
    "15",
    "1",
    "M7.5 11.875L11.875 7.5L7.5 3.125M11.875 7.5H3.125"
  ]
}
function drawIcon(name) {
  const [size,stroke,path] = icons[name]
  const ns = 'http://www.w3.org/2000/svg'
  const svg = document.createElementNS(ns,'svg')
  svg.setAttribute('viewBox','0 0 '+size+' '+size)
  const line = document.createElementNS(ns,'path')
  line.setAttribute('d',path)
  line.setAttribute('stroke-width',stroke)
  svg.append(line)
  return svg
}

function packet(kind, length = 0) {
  const data = new DataView(new ArrayBuffer(5 + length))
  data.setInt32(0, generation)
  data.setUint8(4, kind)
  return data
}
function send(data) {
  if (!generation || socket?.readyState !== WebSocket.OPEN) return
  // 避免断网后积压一串过期按键。
  if (socket.bufferedAmount > 2048) {
    ready = false
    return socket.close()
  }
  socket.send(data.buffer)
}
const divider = document.createElement('input')
divider.type = 'range'
divider.id = 'divider'
divider.setAttribute('aria-label','按键区域高度')
let splitDrag = null
let geometry
const partition = el('partition')
const cover = document.createElement('button')
cover.id = 'cover'
const tray = document.createElement('div')
tray.id = 'tray'
let drawerDrag = null
let slide = null
let divided = false
let padFront = false
try {
  divided = localStorage.getItem('partition') === 'on'
  padFront = localStorage.getItem('partition-panel') === 'pad'
} catch {}

// 前后切换只改层级，键帽位置和触控板的坐标系保持不变。
function showPanel() {
  deck.dataset.front = divided ? (padFront ? 'pad' : 'keyboard') : ''
  cover.hidden = !divided
  cover.setAttribute('aria-label', padFront ? '切换到键盘' : '切换到触控板')
  divider.hidden = divided
  partition.setAttribute('aria-pressed', String(divided))
}
showPanel()
partition.onclick = () => {
  if (contacts.size || splitDrag || drawerDrag || slide) return
  divided = !divided
  showPanel()
  if (geometry) arrange(geometry.normalEnd)
  try { localStorage.setItem('partition', divided ? 'on' : 'off') } catch {}
}
// 仅移动触控板容器，键盘始终留在原位。动画结束后由 CSS 接管位置。
function settleDrawer(nextPad, from) {
  const to = nextPad ? 0 : geometry.travel
  padFront = nextPad
  showPanel()
  tray.style.transform = ''
  cover.style.transform = ''
  cover.classList.remove('dragging')
  try { localStorage.setItem('partition-panel', deck.dataset.front) } catch {}
  if (from === to || matchMedia('(prefers-reduced-motion: reduce)').matches) return
  const options = {duration:200, easing:'cubic-bezier(.2,.75,.25,1)'}
  const offset = y => ({transform:'translateY(' + y + 'px)'})
  slide = tray.animate([offset(from),offset(to)],options)
  cover.animate([{...offset(from-to),backgroundColor:'transparent'},offset(0)],options)
  slide.onfinish = () => { slide = null }
}

function cancelDrawer() {
  drawerDrag = slide = null
  cover.classList.remove('dragging')
  for (const view of [tray,cover]) {
    view.getAnimations().forEach(animation => animation.cancel())
    view.style.transform = ''
  }
}

cover.onpointerdown = e => {
  if (!ready || contacts.size || slide || drawerDrag || e.button !== 0) return
  cover.setPointerCapture(e.pointerId)
  drawerDrag = {id:e.pointerId, y:e.clientY, start:padFront ? 0 : geometry.travel}
}
cover.onpointermove = e => {
  if (drawerDrag?.id !== e.pointerId) return
  const {start,y} = drawerDrag
  const pos = Math.max(0,Math.min(geometry.travel,start + e.clientY - y))
  cover.classList.toggle('dragging', Math.abs(pos-start) > 5)
  tray.style.transform = 'translateY(' + pos + 'px)'
  cover.style.transform = 'translateY(' + (pos-start) + 'px)'
}
cover.onpointerup = e => {
  if (drawerDrag?.id !== e.pointerId) return
  const {start,y} = drawerDrag
  drawerDrag = null
  const dy = e.clientY - y
  const pos = Math.max(0,Math.min(geometry.travel,start + dy))
  const tap = Math.abs(dy) < 6
  const switchPanel = tap || Math.abs(pos-start) >= Math.min(36,geometry.travel*.3)
  settleDrawer(switchPanel ? !padFront : padFront,pos)
}
cover.onpointercancel = cover.onlostpointercapture = e => {
  if (drawerDrag?.id === e.pointerId) cancelDrawer()
}
cover.onclick = e => {
  if (!e.detail && ready && !contacts.size && !slide && !drawerDrag)
    settleDrawer(!padFront,padFront ? 0 : geometry.travel)
}

// 只移动键帽边界，触控板的指针速度不随面板比例改变。
function arrange(bottom) {
  const {height, gap, bar, rows} = geometry
  geometry.normalEnd = Math.round(Math.max(+divider.min, Math.min(+divider.max, bottom)))
  const end = divided ? Math.round(height * .85) : geometry.normalEnd
  const padTop = divided ? height - end : end + bar
  geometry.travel = divided ? end - padTop : 0
  tray.style.height = (height - padTop) + 'px'
  deck.style.setProperty('--travel', geometry.travel + 'px')
  deck.style.setProperty('--strip', padTop + 'px')
  divider.value = end
  divider.style.top = end + 'px'
  const usable = end - 4 * gap
  for (const key of keys) {
    const i = key.row
    const y = i === 5 ? padTop : Math.round(rows[i] * usable) + i * gap
    const b = i === 5 ? height : Math.round(rows[i+1] * usable) + i * gap
    key.bounds[1] = y
    key.bounds[3] = b
    key.style.top = (i === 5 ? 0 : y) + 'px'
    key.style.height = (b-y) + 'px'
    key.style.fontSize = Math.min(key.maxFont,(b-y)*key.scale) + 'px'
  }
}
function rememberSplit() {
  const ratio = geometry.normalEnd / geometry.height
  try { localStorage.setItem(geometry.id, String(ratio)) } catch {}
}
function setupSplit(layout) {
  const starts = [...new Set(layout.keys.map(k => k[1]))]
  const heights = starts.slice(0,5).map(y => layout.keys.find(k => k[1] === y)[3])
  const total = heights.reduce((a,b) => a+b,0)
  const rows = [0]
  for (const h of heights) rows.push(rows[rows.length-1] + h / total)
  const height = layout.h
  const gap = starts[1] - heights[0]
  const bar = Math.min(12,Math.max(7,Math.round(height*.04)))
  const id = layout.w > height ? 'split-wide' : 'split-tall'
  geometry = {height,gap,bar,rows,id}
  keys.forEach(k => {
    k.row = starts.indexOf(k.bounds[1])
  })
  // 中间 60px 宽的区域整高可拖动，横条本身只绘制 3px。
  divider.style.setProperty('--bar', bar + 'px')
  divider.min = Math.min(150+4*gap,Math.floor((height-bar)*.67))
  divider.max = height-bar-Math.min(60,Math.ceil(height*.2))
  let saved
  try { saved = Number(localStorage.getItem(id)) } catch {}
  arrange(saved > 0 && saved < 1 ? saved * height : total + gap * 4)
}

divider.onpointerdown = e => {
  e.preventDefault()
  e.stopPropagation()
  if (!ready || splitDrag || contacts.size || e.button !== 0) return
  // 限制起点，避免移动浏览器把两侧留白也算进触摸区。
  const rect = divider.getBoundingClientRect()
  if (e.clientX < rect.left || e.clientX >= rect.right || e.clientY < rect.top || e.clientY >= rect.bottom) return
  divider.setPointerCapture(e.pointerId)
  splitDrag = {id:e.pointerId, y:e.clientY, start:geometry.normalEnd}
}
divider.onpointermove = e => {
  if (splitDrag?.id === e.pointerId) arrange(splitDrag.start + e.clientY - splitDrag.y)
}
function finishSplit() {
  if (!splitDrag) return
  splitDrag = null
  rememberSplit()
}
divider.onpointerup = divider.onpointercancel = divider.onlostpointercapture = e => {
  if (splitDrag?.id === e.pointerId) finishSplit()
}
window.addEventListener('pagehide',finishSplit)
divider.oninput = () => { arrange(+divider.value); rememberSplit() }

function reset() {
  endVoicePress()
  cancelDrawer()
  finishSplit()
  clearTimeout(moveTimer)
  moveTimer = 0
  moves.clear()
  contacts.clear()
  clearInterval(holding)
  for (const key of keys) key.classList.remove('lit','press','pad')
  if (generation) send(packet(4))
}
function pendingText(active) {
  el('send').disabled = active
  el('cancel').disabled = active
  el('message').readOnly = active
  el('send').textContent = active ? '输入中…' : '输入到电脑'
}
function pause() {
  voiceState = 'idle'
  el('typeText').hidden = true
  pendingText(false)
  reset()
  generation = 0
  ready = false
  size = ''
  editor.close()
  deck.hidden = true
  el('waiting').hidden = false
}
function resize() {
  if (!generation || editor.open) return
  const w = deck.clientWidth, h = deck.clientHeight
  if (size === w + '/' + h) return
  if (w < 120 || h < 72) {
    reset()
    ready = false
    size = ''
    deck.replaceChildren()
    statusText('请扩大键盘窗口')
    return
  }
  statusText('已连接')
  reset()
  size = w + '/' + h
  ready = false
  const data = packet(0,4)
  data.setUint16(5,w)
  data.setUint16(7,h)
  send(data)
}
new ResizeObserver(resize).observe(deck)

// Fn 只替换顶行文字和颜色，保留按键节点、触点和分区拖动状态。
function setLegend(key,label,shift,icon) {
  key.setAttribute('aria-label',label || '触控板')
  const width = key.bounds[2] - key.bounds[0]
  key.maxFont = Math.min(icon ? 25 : 22, width * 1.5 / Math.max(2,icon ? 0 : label.length))
  key.scale = shift ? .39 : .56
  key.textContent = ''
  if (shift) {
    const hint = document.createElement('small')
    hint.textContent = shift
    key.append(hint)
  }
  key.append(icon ? drawIcon(icon) : label)
}

function setLayer([numbers,row]) {
  if (!ready) return
  row.forEach(([label,shift,face],i) => {
    const key = keys[i]
    setLegend(key,label,shift,'')
    key.style.background = face
    key.style.fontSize = Math.min(key.maxFont,(key.bounds[3]-key.bounds[1])*key.scale) + 'px'
  })
  keys.find(k=>k.getAttribute('aria-label')==='Fn')?.classList.toggle('dot',!numbers)
}

function render(layout) {
  if (size !== layout.w + '/' + layout.h) return
  for (const name of ['base','ink','hint','accent','on'])
    document.documentElement.style.setProperty('--' + name,layout[name])
  keys = layout.keys.map(([x,y,w,h,label,shift,icon,face,side]) => {
    const key = document.createElement('div')
    key.className = 'key'
    key.dataset.side = side
    key.dataset.icon = icon
    key.bounds = [x,y,x+w,y+h]
    if (!label && !side) key.classList.add('surface')
    Object.assign(key.style,{left:x+'px',top:y+'px',width:w+'px',height:h+'px',
      background:face})
    if (side) {
      key.setAttribute('aria-label',label)
      key.maxFont = Math.min(22,w*.75)
      key.scale = .56
      const mouse = document.createElement('i')
      mouse.className = side === 'true' ? 'mouse right' : 'mouse'
      key.append(mouse)
    } else setLegend(key,label,shift,icon)
    key.classList.toggle('dot', (label === 'Fn' && !layout.numbers) || (icon === 'capslock' && caps))
    return key
  })
  setupSplit(layout)
  tray.replaceChildren(...keys.filter(key => key.row === 5))
  deck.replaceChildren(...keys.filter(key => key.row !== 5),tray,divider,cover)
  ready = true
  el('typeText').hidden = false
  showVoice(voiceState)
}

function receive(message) {
  lastReply = performance.now()
  if (message === 'pong') return
  const [kind, value] = message.split(/ (.*)/s)
  switch (kind) {
    case 'ok':
      ticket = value
      retries = 0
      el('password').value = ''
      login.hidden = true
      el('leave').hidden = false
      beat = setInterval(() => {
        if (performance.now() - lastReply > 6500) socket.close()
        else if (socket.readyState === WebSocket.OPEN) socket.send(new ArrayBuffer(0))
      },2000)
      break
    case 'voice':
      // 按住状态只在手指仍在屏幕上时有效，迟到的回执不能重新拦截普通键。
      if (value !== 'recording' || voicePress) showVoice(value)
      break
    case 'sent':
      pendingText(false)
      el('message').value = ''
      editor.close()
      break
    case 'failed':
      pendingText(false)
      el('failure').textContent = value
      break
    case 'idle': pause(); statusText('已配对 · 等待远程桌面就绪'); break
    case 'ready':
      generation = Number(value)
      el('waiting').hidden = true
      deck.hidden = false
      statusText('已连接')
      resize()
      break
    case 'layer': setLayer(JSON.parse(value)); break
    case 'layout': render(JSON.parse(value)); break
    case 'caps':
      caps = value === '1'
      deck.querySelector('[data-icon="capslock"]')?.classList.toggle('dot',caps)
      break
    case 'lit': {
      const lit = new Set(value ? value.split(',').map(Number) : [])
      keys.forEach((k,i) => k.classList.toggle('lit',lit.has(i)))
      break
    }
    case 'pad':
      for (const k of keys) if (k.dataset.side) k.classList.toggle('pad',k.dataset.side === value)
      break
    default:
      if (ticket && kind === 'busy') return
      ticket = null
      statusText(({busy:'已有设备连接',wait:'请稍后再试',denied:'密码不正确或配对已过期'})[kind] || '连接异常')
  }
}
function connect(password) {
  clearTimeout(retry)
  if (socket || document.hidden || (password === undefined && !ticket)) return
  statusText('正在连接…')
  const ws = socket = new WebSocket((location.protocol === 'https:' ? 'wss://' : 'ws://') + location.host + '/input')
  ws.onopen = () => {
    ws.send(ticket ? 'r' + ticket : 'p' + password)
    password = ''
  }
  ws.onmessage = event => receive(event.data)
  ws.onclose = () => {
    socket = null
    clearInterval(beat)
    pause()
    if (ticket && !document.hidden && ++retries > 8) ticket = null
    if (ticket) {
      statusText('连接中断，正在重连…')
      retry = setTimeout(() => connect(),1200)
    } else {
      if (login.hidden || el('status').textContent === '正在连接…') statusText('连接已断开')
      el('message').value = ''
      el('waiting').hidden = true
      login.hidden = false
      el('leave').hidden = true
    }
  }
}
const noPassword = el('password').disabled
login.onsubmit = e => {
  e.preventDefault()
  connect(noPassword ? '' : el('password').value)
}
let firstVisit = noPassword && document.hidden
if (noPassword && !firstVisit) connect('')
el('leave').onclick = () => {
  ticket = null
  el('message').value = ''
  clearTimeout(retry)
  socket?.close()
  el('waiting').hidden = true
  login.hidden = false
  el('leave').hidden = true
  statusText('已断开')
}
// 主屏幕独立窗口不再请求网页全屏，避免 Safari 在连续触摸时弹出全屏警告。
const standalone = matchMedia('(display-mode: standalone)')
const install = el('install')
const appleMobile = /iPhone|iPad|iPod/.test(navigator.userAgent) ||
  (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1)
let installPrompt
let installed = false
function updateWindowActions() {
  const appWindow = standalone.matches || navigator.standalone === true
  el('expand').hidden = appWindow || !document.fullscreenEnabled
  install.hidden = appWindow || installed || !!document.fullscreenElement ||
    !(appleMobile || /Android/.test(navigator.userAgent) || installPrompt)
}
standalone.addEventListener('change',updateWindowActions)
document.addEventListener('fullscreenchange',updateWindowActions)
window.addEventListener('beforeinstallprompt', e => {
  if (!/Android/.test(navigator.userAgent)) return
  e.preventDefault()
  installPrompt = e
  updateWindowActions()
})
window.addEventListener('appinstalled', () => {
  installed = true
  installPrompt = null
  updateWindowActions()
})
install.onclick = async () => {
  if (contacts.size || drawerDrag || splitDrag) return
  // 系统安装提示只能使用一次。自签名站点可能只提供浏览器菜单入口。
  if (installPrompt) {
    const prompt = installPrompt
    installPrompt = null
    try {
      await prompt.prompt()
      return
    } catch {}
  }
  el('home-steps').textContent = appleMobile
    ? '在 Safari 中轻点「分享」→「添加到主屏幕」。如有「作为 Web App 打开」，请开启后再添加。'
    : '在 Chrome 菜单中选择「添加到主屏幕」，再选择安装或创建快捷方式。'
  el('home').showModal()
}
el('home-close').onclick = () => el('home').close()
updateWindowActions()
el('expand').onclick = () => document.fullscreenElement ? document.exitFullscreen() : document.documentElement.requestFullscreen()
el('typeText').onclick = () => {
  if (!ready || voicePress || voiceState !== 'idle' || contacts.size) return
  reset()
  el('failure').textContent = ''
  editor.showModal()
  el('message').focus()
}
editor.oncancel = e => { if (el('send').disabled) e.preventDefault() }
el('cancel').onclick = () => editor.close()
editor.onclose = resize
el('send').onclick = () => {
  const bytes = new TextEncoder().encode(el('message').value)
  if (bytes.length && ready) {
    const data = packet(5,bytes.length)
    new Uint8Array(data.buffer,5).set(bytes)
    el('failure').textContent = ''
    pendingText(true)
    send(data)
  } else if (!bytes.length) editor.close()
}

// 按下和抬起立即发送，短时间内的连续移动只保留每个手指的最后位置。
function keyContact(kind,id,index) {
  const data = packet(kind,kind === 1 ? 6 : 4)
  if (kind === 1) data.setInt16(5,index)
  data.setInt32(data.byteLength-4,id)
  send(data)
}

function points(kind,list,index = -1) {
  const extra = kind === 1 ? 2 : 0
  const data = packet(kind,list.length*12 + extra)
  if (extra) data.setInt16(5,index)
  list.forEach(({id,x,y},i) => {
    data.setInt32(5+extra+i*12,id)
    data.setFloat32(9+extra+i*12,x)
    data.setFloat32(13+extra+i*12,y)
  })
  send(data)
}
let lastMove = -Infinity
// 只对移动包退让，按下和松开仍通过 flush 立即提交。
function motionInterval() {
  const queued = socket?.bufferedAmount || 0
  if (queued > 512) return 32
  if (queued > 128) return 16
  return 8
}
function flush() {
  clearTimeout(moveTimer)
  moveTimer = 0
  if (moves.size) {
    lastMove = performance.now()
    points(2,[...moves.values()])
  }
  moves.clear()
}
// 发送队列繁忙时只保留每个触点的最新绝对位置，按下和抬起仍立即刷新。
function flushMotion() {
  if (socket?.bufferedAmount > 512 && moves.size) {
    moveTimer = setTimeout(flushMotion,motionInterval())
    return
  }
  flush()
}
function point(e) {
  const rect = deck.getBoundingClientRect()
  return {id:e.pointerId,x:e.clientX-rect.left,y:e.clientY-rect.top}
}
// 保留密码框和文字编辑器的选中、复制及粘贴。
document.addEventListener('selectstart', e => {
  if (!e.target.closest?.('input,textarea')) e.preventDefault()
})
deck.oncontextmenu = e => e.preventDefault()
let holding
// 只传按键状态，录音和权限申请均在运行 S Remote 的手机上完成。
function voiceEvent(action) {
  const data = packet(7,1)
  data.setUint8(5,action)
  send(data)
}

function showVoice(state) {
  voiceState = state
  const key = deck.querySelector('[data-icon="deck_mic"]')
  key?.classList.toggle('processing',state === 'processing')
  const listening = state === 'listening'
  key?.classList.toggle('listening',listening)
  key?.setAttribute('aria-label',listening ? '结束录音并输入' : '语音输入')
  key?.setAttribute('aria-disabled',String(state === 'panel' || state === 'processing'))
  el('typeText').disabled = state !== 'idle'
  const hint = voicePress?.sliding ? '移回继续录音' : '正在录音 · 上滑取消'
  statusText(({recording:hint,listening:'正在录音 · 再点结束',panel:'请在手机上操作',processing:'正在识别…'})[state] || '已连接')
}

function beginVoice(e,key) {
  if (voiceState === 'processing' || contacts.size) return
  deck.setPointerCapture(e.pointerId)
  window.playKeySound?.()
  key.classList.add('press')
  const press = voicePress = {
    id:e.pointerId,key,y:e.clientY,at:e.timeStamp,sliding:false,stopping:voiceState !== 'idle'
  }
  voiceEvent(press.stopping ? 6 : 0)
  press.timer = setTimeout(() => {
    press.held = true
    voiceEvent(1)
  },250)
  holding = setInterval(() => send(packet(6)),450)
}

function moveVoice(e) {
  if (voicePress?.id !== e.pointerId) return
  const sliding = voicePress.y - e.clientY >= 48
  if (sliding === voicePress.sliding) return
  voicePress.sliding = sliding
  voiceEvent(sliding ? 2 : 3)
  showVoice(voiceState)
}

function endVoicePress() {
  if (!voicePress) return
  clearTimeout(voicePress.timer)
  clearInterval(holding)
  voicePress.key.classList.remove('press')
  voicePress = null
}

deck.onpointerdown = e => {
  if (voicePress) return reset()
  if (voiceState === 'panel') return
  if (e.target === cover || drawerDrag || slide || !ready || splitDrag || contacts.size >= 10) return
  e.preventDefault()
  const p = point(e)
  const key = keys.find(({row,bounds:[l,t,r,b]}) =>
    (!divided || (row === 5) === padFront) && p.x>=l && p.x<r && p.y>=t && p.y<b)
  if (!key) return
  flush()
  const first = contacts.values().next().value
  if (first && (first.row === 5) !== (key.row === 5)) return
  if (key.dataset.icon === 'deck_mic') {
    beginVoice(e,key)
    return
  }
  if (voiceState === 'listening' || voiceState === 'recording') return
  deck.setPointerCapture(p.id)
  if (!contacts.size) {
    lastMove = -Infinity
    holding = setInterval(() => send(packet(6)),450)
  }
  contacts.set(p.id,key)
  key?.classList.add('press')
  if (key.row === 5) points(1,[p],keys.indexOf(key))
  else keyContact(1,p.id,keys.indexOf(key))
  if (key.row !== 5 || key.dataset.side) window.playKeySound?.()
}
deck.onpointermove = e => {
  if (voicePress) return moveVoice(e)
  if (contacts.get(e.pointerId)?.row !== 5) return
  moves.set(e.pointerId,point(e))
  // 多指移动按触点合并，避免平行滑动时先到的一指被识别为捏合。
  const interval = motionInterval()
  const wait = interval - (performance.now() - lastMove)
  if (contacts.size > 1 && wait <= 0) {
    if (!moveTimer) moveTimer = setTimeout(flushMotion, interval)
  } else if (wait <= 0 && !moveTimer) flushMotion()
  else if (!moveTimer) moveTimer = setTimeout(flushMotion,wait)
}
deck.onpointerup = e => {
  if (voicePress?.id === e.pointerId) {
    moveVoice(e)
    if (voicePress.sliding) return reset()
    const held = voicePress.held || e.timeStamp - voicePress.at >= 250
    const submitting = voicePress.stopping || held
    voiceEvent(held ? 5 : 4)
    endVoicePress()
    // WebSocket 按序送达，后续按键一定排在松手之后，不必等手机往返一次。
    if (submitting && (voiceState === 'recording' || voiceState === 'listening')) showVoice('processing')
    return
  }
  const key = contacts.get(e.pointerId)
  if (!key) return
  key.classList.remove('press')
  contacts.delete(e.pointerId)
  if (!contacts.size) clearInterval(holding)
  if (key.row !== 5) return keyContact(3,e.pointerId)
  const p = point(e)
  // 抬手前把同批触点一起送出，避免最后一段平移被拆成两次指距变化。
  if (moves.size > 1 || (moves.size && !moves.has(p.id))) moves.set(p.id,p)
  else moves.delete(p.id)
  flush()
  points(3,[p])
}
deck.onpointercancel = deck.onlostpointercapture = e => {
  if (voicePress?.id === e.pointerId || contacts.has(e.pointerId)) reset()
}

window.addEventListener('blur',reset)
document.addEventListener('visibilitychange',() => {
  if (document.hidden) { reset(); socket?.close() }
  else {
    connect(firstVisit ? '' : undefined)
    firstVisit = false
  }
})
