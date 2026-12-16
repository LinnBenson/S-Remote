'use strict';

// 音频只在浏览器内播放，静音时不创建音频上下文，也不请求音频文件。
(() => {
  const menu = document.getElementById('sound')
  const speaker = document.getElementById('speaker')
  const Audio = window.AudioContext || window.webkitAudioContext
  const buffers = new Map()
  let context, selected = 'off', revision = 0

  function load(name) {
    if (!buffers.has(name)) {
      context ??= new Audio({latencyHint:'interactive'})
      const pending = fetch('/' + name + '.wav')
        .then(response => {
          if (!response.ok) throw new Error('按键音加载失败')
          return response.arrayBuffer()
        })
        .then(bytes => context.decodeAudioData(bytes))
        .catch(error => {
          buffers.delete(name)
          throw error
        })
      buffers.set(name,pending)
    }
    return buffers.get(name)
  }

  async function play() {
    if (selected === 'off' || !Audio) return
    const current = ++revision
    try {
      const buffer = load(selected)
      if (context.state !== 'running') await Promise.all([context.resume(),buffer])
      const sound = await buffer
      // 加载期间切换音色或连续点按时，不补播过期的按键音。
      if (current !== revision || document.hidden) return
      const source = context.createBufferSource()
      source.buffer = sound
      source.connect(context.destination)
      source.start()
    } catch {
      // 浏览器限制音频时仍允许正常输入。
    }
  }

  function choose(name, preview) {
    menu.value = name
    if (!menu.value) menu.value = 'off'
    selected = menu.value
    revision++
    speaker.classList.toggle('enabled',selected !== 'off')
    speaker.title = '按键音效 · ' + menu.selectedOptions[0].textContent
    if (selected === 'off') {
      if (context?.state === 'running') context.suspend().catch(() => {})
    } else if (preview) play()
    else if (Audio) load(selected).catch(() => {})
  }

  let saved
  try { saved = localStorage.getItem('key-sound') } catch {}
  menu.onchange = () => {
    choose(menu.value,true)
    try { localStorage.setItem('key-sound',selected) } catch {}
  }
  window.playKeySound = play
  choose(saved || 'off',false)
})()
