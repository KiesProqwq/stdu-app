import { createRouter } from './router.js'
import { floorPlan } from './plan.js'

const $ = (id) => document.getElementById(id)
const qualityKey = 'stdu.map.quality.v1'
const qualities = { fast: '流畅', hd: '高清', ultra: '极致' }
const timePresets = new Set(['auto', 'dawn', 'day', 'dusk', 'night'])
const phaseShort = { dawn: '晨', day: '昼', dusk: '暮', night: '夜' }
function initialTime(q) {
  const raw = (q.get('time') || '').trim().toLowerCase()
  if (timePresets.has(raw)) return raw
  if (/^\d{1,2}(?::\d{2}|\.\d+)?$/.test(raw)) {
    const [h, m = 0] = raw.includes(':') ? raw.split(':').map(Number) : [Number(raw), 0]
    if (Number.isFinite(h) && Number.isFinite(m) && h >= 0 && h <= 24 && m >= 0 && m < 60)
      return String(Math.min(24, h + m / 60))
  }
  return 'auto'
}
function initialQuality(q) {
  let value = q.get('quality')
  if (!value) {
    try {
      value = localStorage.getItem(qualityKey)
    } catch {
      /* Storage can be disabled in WebView. */
    }
  }
  return Object.prototype.hasOwnProperty.call(qualities, value) ? value : 'hd'
}
const icons = {
  wide: 'M4 10V4h6 M14 4h6v6 M20 14v6h-6 M10 20H4v-6',
  shrink: 'M10 4v6H4 M14 4v6h6 M14 20v-6h6 M10 20v-6H4',
  trees: 'M6 21v-4m0 0H2l3-5H3l4-8 4 8H9l3 5H6zm10 4v-6m-3-2c-1-1-1-3 0-5l3-6 4 7c3 6-2 8-5 7M2 21h20',
  swap: 'M7 20V4l-4 4M7 4l4 4m6-4v16l-4-4m4 4 4-4',
  reset: 'M12 2v4m0 12v4M2 12h4m12 0h4M20 12a8 8 0 1 1-16 0 8 8 0 1 1 16 0M14 12a2 2 0 1 1-4 0 2 2 0 1 1 4 0',
  plus: 'M5 12h14M12 5v14',
  minus: 'M5 12h14',
  close: 'm5 5 14 14M19 5 5 19',
  share: 'M12 15V3m-4 4 4-4 4 4M6 10H4v10h16V10h-2',
  layers: 'm2 7 10-5 10 5-10 5zM2 12l10 5 10-5M2 17l10 5 10-5',
  pin: 'M20 10c0 6-8 12-8 12S4 16 4 10a8 8 0 0 1 16 0zm-5 0a3 3 0 1 1-6 0 3 3 0 1 1 6 0',
  gate: 'M3 21h18M6 21V3h12v18M9 21V6l6 2v13m-3-8h.1',
  route:
    'M7 5h10a4 4 0 0 1 0 8H7a3 3 0 0 0 0 6h10M5 5a2 2 0 1 1-4 0 2 2 0 1 1 4 0m17 14a2 2 0 1 1-4 0 2 2 0 1 1 4 0',
}
function icon(name) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg')
  svg.setAttribute('viewBox', '0 0 24 24')
  const path = document.createElementNS(svg.namespaceURI, 'path')
  path.setAttribute('d', icons[name])
  svg.append(path)
  return svg
}
for (const el of document.querySelectorAll('[data-icon]')) el.prepend(icon(el.dataset.icon))
function element(tag, text, cls) {
  const el = document.createElement(tag)
  if (cls) el.className = cls
  el.textContent = text
  return el
}
function button(parent, name, action, glyph) {
  const el = element('button', name)
  if (glyph) el.prepend(icon(glyph))
  el.onclick = action
  parent.append(el)
  return el
}
function options(id, items, value, onChange) {
  $(id).replaceChildren()
  for (const [key, name] of items) {
    const el = button($(id), name, () => onChange(key))
    el.setAttribute('aria-pressed', key === value)
  }
}
let timer
function toast(message, delay = 3000) {
  clearTimeout(timer)
  $('toast').textContent = message
  $('toast').hidden = !message
  if (delay) timer = setTimeout(() => ($('toast').hidden = true), delay)
}

async function init() {
  toast('正在加载楼层数据…', 0)
  const q = new URL(location.href).searchParams
  const initialView = q.get('view') === '2d' ? '2d' : '3d'
  const initialEnv = q.get('env') !== '0'
  const initialBuilding = q.get('building')
  const wantOutdoorNow = initialEnv && (initialView === '3d' || !initialBuilding || initialBuilding === 'all')
  const campusFetch = fetch(new URL('./campus.json', import.meta.url))
  let outdoorRequest = wantOutdoorNow
    ? fetch(new URL('./outdoor.json', import.meta.url)).then(async (r) => {
        if (!r.ok) throw new Error('Missing campus environment')
        return r.json()
      })
    : null
  let sceneModule = initialView === '3d' ? import('./scene.js') : null
  const response = await campusFetch
  if (!response.ok) throw new Error('Map data unavailable')
  const data = await response.json()
  const router = createRouter(data)
  const from = router.byId.get(q.get('from')),
    to = router.byId.get(q.get('to'))
  const modes = [
    ['fastest', '最快'],
    ['fewer_stairs', '少爬楼'],
    ['step_free', '不走楼梯'],
  ]
  const buildings = [
    ['all', '总览'],
    ...Object.entries(data.buildings).map(([k, b]) => [k, k === 'A' ? '基础楼' : b.name]),
  ]
  const building = buildings.some(([k]) => k === q.get('building'))
    ? q.get('building')
    : (from || to)?.f[0] || (q.has('floor') ? 'A' : 'all')
  const floor = Number(q.get('floor'))
  const state = {
    building,
    from,
    to,
    floor: Number.isInteger(floor) && floor >= 1 && floor <= data.buildings[building]?.count ? floor : 0,
    mode: modes.find(([k]) => k === q.get('mode'))?.[0] || 'fastest',
    signs: q.get('signage') !== '0',
    environment: q.get('env') !== '0',
    quality: initialQuality(q),
    time: initialTime(q),
    view: q.get('view') === '2d' ? '2d' : '3d',
    explode: Math.max(0, Math.min(10, Number(q.get('explode')) || 0)),
  }
  function enterBuilding(b) {
    state.building = b
    state.floor = 0
    state.explode = 0
    update()
  }
  const plan = floorPlan($('plan'), data, (n) => select(!state.from ? 'from' : 'to', n), enterBuilding)
  let scene,
    loading,
    revision = 0,
    picking
  const main = document.querySelector('main')
  const focus = (f) => {
    state.building = f === 'all' ? 'all' : f[0]
    state.floor = f === 'all' ? 0 : Number(f.slice(3))
    main.classList.remove('expanded')
  }
  function select(field, n) {
    state[field] = n
    focus(n.f)
    $('picker').close()
    $('scroll').scrollTop = 0
    update()
  }
  function list() {
    const choices = $('choices')
    choices.replaceChildren()
    const b = state.building
    const found = router.search($('query').value).sort((a, c) => {
      const priority = (n) => (n.f[0] === b ? 0 : 3) + (n.kind === 'exit' ? 0 : /^\d+$/.test(n.name) ? 1 : 2)
      return priority(a) - priority(c) || a.f.localeCompare(c.f) || a.name.localeCompare(c.name)
    })
    if (!found.length) choices.append(element('p', '没有匹配的地点。试试“一教 201”或“南门”。'))
    for (const n of found) {
      const el = button(
        choices,
        router.title(n),
        () => select(picking, n),
        n.kind === 'exit' ? 'gate' : 'pin',
      )
      const types = { classroom: '教室', exit: '出入口', elevator: '电梯' }
      el.append(element('small', n.fn || types[n.kind] || n.id.split('-').pop()))
    }
    choices.scrollTop = 0
  }
  for (const key of ['from', 'to'])
    $(key).onclick = () => {
      picking = key
      $('picker').querySelector('h2').textContent = key === 'from' ? '选择起点' : '选择终点'
      $('query').value = ''
      list()
      $('picker').showModal()
      $('query').focus()
    }
  $('query').oninput = list
  $('swap').onclick = () => {
    ;[state.from, state.to] = [state.to, state.from]
    if (state.from) focus(state.from.f)
    update()
  }
  $('clear').onclick = () => {
    state.from = state.to = undefined
    update()
  }
  $('signage').onchange = (e) => {
    state.signs = e.target.checked
    update()
  }
  $('explode').oninput = (e) => {
    state.explode = Number(e.target.value)
    update()
  }
  $('handle').onclick = () => main.classList.toggle('expanded')
  $('quality').onchange = (event) => {
    state.quality = event.target.value
    try {
      localStorage.setItem(qualityKey, state.quality)
    } catch {
      /* URL retains this choice. */
    }
    update()
  }
  $('lighting').onchange = (event) => {
    state.time = event.target.value
    update()
  }
  function syncPhaseUi(phase) {
    if (!phase) return
    $('stage').dataset.phase = phase
    const autoOpt = $('lighting').querySelector('option[value="auto"]')
    if (autoOpt) autoOpt.textContent = '实时·' + (phaseShort[phase] || '昼')
  }
  setInterval(() => {
    if (state.view === '3d' && state.time === 'auto' && !document.hidden) scene?.refreshTime?.()
  }, 60000)
  document.addEventListener('visibilitychange', () => {
    if (!document.hidden && state.view === '3d' && state.time === 'auto') scene?.refreshTime?.()
  })
  function wide(active) {
    main.classList.remove('expanded')
    main.classList.toggle('wide', active)
    const el = $('wide')
    el.setAttribute('aria-pressed', active)
    el.title = active ? '显示路线面板' : '放大地图区域'
    el.setAttribute('aria-label', el.title)
    el.replaceChildren(icon(active ? 'shrink' : 'wide'))
  }
  $('wide').onclick = () => wide(!main.classList.contains('wide'))
  document.addEventListener('keydown', (e) => {
    if (e.key === 'Escape' && main.classList.contains('wide')) wide(false)
  })
  $('share').onclick = async () => {
    const link = new URL(location.href)
    link.searchParams.delete('embed')
    try {
      if (navigator.share) await navigator.share({ title: document.title, url: link.href })
      else {
        await navigator.clipboard.writeText(link.href)
        toast('链接已复制')
      }
    } catch (error) {
      if (error.name !== 'AbortError') window.prompt('复制地图链接', link.href)
    }
  }
  const viewer = () => (state.view === '3d' ? scene : plan)
  $('plus').onclick = () => viewer()?.zoom(1.35)
  $('minus').onclick = () => viewer()?.zoom(1 / 1.35)
  $('reset').onclick = () => viewer()?.reset()
  $('environment').onclick = () => {
    state.environment = !state.environment
    update()
  }

  function results() {
    const { from, to, mode, route } = state
    const out = $('result')
    out.replaceChildren()
    $('nearby').replaceChildren()
    $('guide').hidden = !!from
    if (from && to) {
      if (!route)
        out.append(
          element(
            'p',
            mode === 'step_free'
              ? '找不到全程避开楼梯的路线。请确认现场通行条件。'
              : '未找到路线，请更换地点或关闭指示牌限制。',
            'note',
          ),
        )
      else {
        const summary = element(
          'div',
          Math.round(route.m) + ' 米 · ' + (route.levels ? '换层 ' + route.levels + ' 次' : '无需换层'),
          'summary',
        )
        const time = route.s < 60 ? Math.ceil(route.s) + ' 秒' : Math.ceil(route.s / 60) + ' 分钟'
        summary.prepend(element('strong', '约 ' + time))
        out.append(summary)
        for (const hint of route.hints) out.append(element('p', hint, 'note'))
        route.steps.forEach(({ f, text }, i) => {
          const el = button(out, text, () => {
            focus(f)
            update()
          })
          el.className = 'step'
          el.prepend(element('b', i + 1))
        })
      }
    }
    if (mode === 'step_free')
      out.append(element('p', '仅排除楼梯，电梯开放情况和无障碍设施请现场确认。', 'note'))
    if (from) {
      out.append(element('h2', '从起点找最近的'))
      for (const [key, name] of [
        ['toilet', '卫生间'],
        ['elevator', '电梯'],
        ['exit', '出口'],
      ]) {
        button($('nearby'), name, () => {
          const n = router.solve(from.id, '', mode, false, key)
          if (!n) return toast('本楼当前模式下没有可达的' + name)
          select('to', n)
        })
      }
    } else {
      $('gates').replaceChildren()
      const b = to?.f[0] || (state.building === 'all' ? 'A' : state.building)
      for (const n of router.places.filter(
        (n) => n.kind === 'exit' && n.f[0] === b && !n.name.includes('内院'),
      )) {
        button($('gates'), data.buildings[b].name + n.name, () => select('from', n), 'gate')
      }
    }
  }
  for (const [a, b, label, kind] of [
    ['A-F1-ENTS', 'A-F4-R05', '基础楼南门 → 基础楼 405', '跨层'],
    ['B-F2-R01', 'C-F3-R02', '一教 201 → 二教 302', '跨楼'],
  ]) {
    button(
      $('samples'),
      label,
      () => {
        state.from = router.byId.get(a)
        state.to = router.byId.get(b)
        state.mode = 'fastest'
        state.building = a[0] === b[0] ? a[0] : 'all'
        state.floor = state.view === '2d' && state.building !== 'all' ? 1 : 0
        state.explode = state.building === 'all' ? 0 : 4
        main.classList.remove('expanded')
        $('scroll').scrollTop = 0
        update()
      },
      'route',
    ).append(element('small', kind))
  }
  let shownQuality, notice
  function ensureOutdoor() {
    if (data.outdoor) return Promise.resolve(data.outdoor)
    outdoorRequest ??= fetch(new URL('./outdoor.json', import.meta.url)).then(async (r) => {
      if (!r.ok) throw new Error('Missing campus environment')
      return r.json()
    })
    return outdoorRequest
      .then((outdoor) => {
        data.outdoor = outdoor
        return outdoor
      })
      .catch((err) => {
        outdoorRequest = null
        throw err
      })
  }
  function downgrade(error, quality) {
    if (state.quality !== quality || state.view !== '3d') return
    console.warn('Quality fallback', quality, error)
    state.quality = quality === 'ultra' ? 'hd' : 'fast'
    notice = qualities[quality] + '画质暂不可用，已切换为' + qualities[state.quality]
    update()
  }
  async function render() {
    const id = ++revision
    const outdoors = state.environment && (state.view === '3d' || state.building === 'all')
    const blockForOutdoor = outdoors && !data.outdoor && (state.view === '2d' || state.building === 'all')
    if (blockForOutdoor) {
      toast('正在加载校园环境…', 0)
      try {
        await ensureOutdoor()
      } catch (err) {
        if (id === revision) disableEnvironment(err)
        return
      }
      if (id !== revision) return
    } else if (outdoors && !data.outdoor) {
      ensureOutdoor().catch(() => {})
    }
    $('credit').hidden = !outdoors
    $('stage').classList.toggle('outdoors', outdoors)
    if (state.view === '2d') {
      scene?.hide()
      $('plan').hidden = false
      plan.show({ ...state })
      toast('')
      return
    }
    try {
      if (shownQuality !== state.quality) toast('正在加载' + qualities[state.quality] + '模型…', 0)
      loading ??= (sceneModule ?? (sceneModule = import('./scene.js'))).then((m) =>
        m.createScene(
          $('viewport'),
          data,
          () => {
            state.view = '2d'
            update()
            toast('三维视图已暂停，已切换为平面图')
          },
          enterBuilding,
          downgrade,
          {
            ensureOutdoor,
            onPhase: syncPhaseUi,
            onNotice: (message) => {
              if (message && state.view === '3d') toast(message)
            },
            onEnvError: (err) => {
              if (state.environment && state.view === '3d') disableEnvironment(err)
            },
          },
        ),
      )
      scene = await loading
      if (id !== revision) {
        if (state.view === '2d') scene.hide()
        return
      }
      const warning = await scene.show({ ...state })
      if (id === revision) {
        shownQuality = state.quality
        $('plan').hidden = true
        toast(notice || warning || '')
        notice = ''
      }
    } catch (error) {
      if (id !== revision) return
      if (error.quality) {
        downgrade(error, error.quality)
        return
      }
      if (state.environment && scene) {
        disableEnvironment(error)
        return
      }
      console.warn('3D unavailable', error)
      if (!scene) {
        loading = null
        sceneModule = null
      }
      state.view = '2d'
      update()
      toast('三维模型暂不可用，已切换为平面图')
    }
  }
  function disableEnvironment(error) {
    console.warn('Campus environment unavailable', error)
    state.environment = false
    update()
    toast('周边环境暂不可用，已保留教学楼视图')
  }
  function update() {
    const { building, from, to, mode, view, signs, explode } = state
    const all = building === 'all'
    if (!all && !state.floor && view === '2d') state.floor = 1
    const floor = state.floor
    state.route = from && to ? router.solve(from.id, to.id, mode, signs) : null
    options('buildings', buildings, building, enterBuilding)
    $('quality-box').hidden = view !== '3d'
    $('quality').value = state.quality
    $('time-box').hidden = view !== '3d'
    $('lighting').value = timePresets.has(state.time) ? state.time : 'auto'
    $('environment').hidden = view === '2d' && !all
    $('environment').setAttribute('aria-pressed', state.environment)
    options(
      'views',
      [
        ['2d', '2D'],
        ['3d', '3D'],
      ],
      view,
      (v) => {
        state.view = v
        update()
      },
    )
    const floors = Array.from({ length: data.buildings[building]?.count || 0 }, (_, i) => [
      i + 1,
      i + 1 + 'F',
    ]).reverse()
    if (view === '3d') floors.unshift([0, '整栋'])
    $('floors').hidden = all
    options('floors', floors, floor, (f) => {
      state.floor = f
      update()
    })
    const stops = new Set(state.route?.hops.flatMap((h) => [h.a.f, h.b.f]))
    floors.forEach(([lv], i) =>
      $('floors').children[i].classList.toggle('stop', stops.has(building + '-F' + lv)),
    )
    options('modes', modes, mode, (k) => {
      state.mode = k
      update()
    })
    $('signage').checked = signs && mode !== 'step_free'
    $('signage').disabled = mode === 'step_free'
    $('explode').value = explode
    $('split').hidden = all || view !== '3d' || !!floor
    $('legend').hidden = view !== '2d' || all
    const title = all
      ? state.environment
        ? '校本部 · 校园总览'
        : '校本部 · 教学楼总览'
      : (building === 'A' ? '基础教学楼' : '第' + data.buildings[building].name[0] + '教学楼') +
        (floor ? ' · ' + floor + 'F' : '')
    $('caption').replaceChildren(
      element('strong', title),
      element(
        'span',
        view === '3d'
          ? all
            ? '点楼名进入 · 拖动旋转 · 双指缩放与平移'
            : '拖动旋转 · 双指缩放与平移'
          : all
            ? '点楼名进入 · 滚轮或双指缩放'
            : '点选房间 · 滚轮或双指缩放',
      ),
    )
    for (const key of ['from', 'to']) {
      $(key).classList.toggle('selected', !!state[key])
      $(key).querySelector('span').textContent = state[key]
        ? router.title(state[key])
        : key === 'from'
          ? '选择起点'
          : '想去哪里？'
    }
    results()
    const params = new URLSearchParams({ building, view, mode, signage: signs ? '1' : '0' })
    params.set('quality', state.quality)
    if (state.time !== 'auto') params.set('time', state.time)
    if (floor) params.set('floor', floor)
    if (explode) params.set('explode', explode)
    if (!state.environment) params.set('env', '0')
    if (from) params.set('from', from.id)
    if (to) params.set('to', to.id)
    if (q.get('embed') === '1') params.set('embed', '1')
    history.replaceState(null, '', location.pathname + '?' + params)
    render()
  }
  update()
}
init().catch((err) => {
  console.error(err)
  toast('地图加载失败，请检查网络并刷新页面', 0)
})
