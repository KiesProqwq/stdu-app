function surroundings(ctx, outdoor, xy, scale) {
  const draw = (points, fill, stroke, width = 1) => {
    ctx.beginPath()
    for (const p of points) ctx.lineTo(...xy(p))
    if (fill) {
      ctx.closePath()
      ctx.fillStyle = fill
      ctx.fill()
    }
    if (stroke) {
      ctx.strokeStyle = stroke
      ctx.lineWidth = width
      ctx.stroke()
    }
  }
  draw(outdoor.boundary, '#d6e8d3', '#abc8af', 1.5)
  const colors = {
    lawn: '#bcdbaf',
    trees: '#aed4a9',
    sports: '#9acfbf',
    parking: '#c8d3d2',
    plaza: '#efeada',
    water: '#b7d9ee',
  }
  for (const a of outdoor.areas) draw(a.polygon, colors[a.kind] || '#cde4be', '#ffffff90')
  ctx.lineJoin = ctx.lineCap = 'round'
  for (const w of outdoor.ways) {
    const road = w.kind === 'service_road'
    draw(w.coords, null, road ? '#ffffff' : '#fffcf4', Math.max(1, (w.width_m || (road ? 7 : 2.3)) * scale))
  }
  for (const b of outdoor.context_buildings) draw(b.footprint, '#e4ded3', '#a9a99f')
}

export function floorPlan(canvas, data, choose, enterBuilding) {
  const ctx = canvas.getContext('2d')
  const colors = {
    corridor: '#f9faf8',
    hall: '#fcfcf9',
    lobby: '#fcfcf9',
    classroom: '#c7e9df',
    toilet: '#bfddfb',
    stair: '#ffdda2',
    elevator: '#ffc678',
    lecture_hall: '#c7e9df',
  }
  let state,
    zoom = 1,
    dx = 0,
    dy = 0,
    hits = []
  const size = () => [canvas.clientWidth, canvas.clientHeight]
  function draw() {
    if (!state || canvas.hidden) return
    const { building, floor, route, from, to } = state
    const [w, h] = size(),
      ratio = Math.min(3, devicePixelRatio)
    canvas.width = w * ratio
    canvas.height = h * ratio
    ctx.scale(ratio, ratio)
    const all = building === 'all'
    const outdoor = all && state.environment && data.outdoor
    const ids = all ? Object.keys(data.buildings).map((b) => b + '-F1') : [building + '-F' + floor]
    const shapes = ids
      .flatMap((f) => data.floors[f])
      .sort((a, b) => Number(b.kind === 'corridor') - Number(a.kind === 'corridor'))
    const bounds = (axis) => {
      const x =
        outdoor && !route
          ? outdoor.boundary.map((p) => p[axis])
          : shapes.flatMap((s) => s.p.map((p) => p[axis]))
      return [Math.min(...x), Math.max(...x)]
    }
    const [left, right] = bounds(0),
      [low, high] = bounds(1)
    const portrait = w < 760 && matchMedia('(orientation: portrait)').matches
    const scale =
      Math.max(
        0.1,
        Math.min((w - (all ? 46 : 94)) / (right - left), (h - (portrait ? 228 : 155)) / (high - low)),
      ) * zoom
    const xy = ([x, y]) => [
      (w - (all ? 0 : 28)) / 2 + dx + (x - (left + right) / 2) * scale,
      h / 2 + dy - (portrait ? 12 : 0) + ((high + low) / 2 - y) * scale,
    ]
    const labels = [],
      occupied = []
    hits = []
    if (outdoor) {
      surroundings(ctx, outdoor, xy, scale)
      for (const [id, b] of Object.entries(data.buildings)) {
        const shape = new Path2D()
        for (const p of b.ring) shape.lineTo(...xy(p))
        shape.closePath()
        ctx.fillStyle = '#78d0bc'
        ctx.fill(shape)
        ctx.strokeStyle = '#278974'
        ctx.lineWidth = 1.5
        ctx.stroke(shape)
        hits.push({ shape, id })
      }
    }
    function dot([x, y], color, r) {
      ctx.beginPath()
      ctx.arc(x, y, r, 0, 2 * Math.PI)
      ctx.fillStyle = color
      ctx.fill()
      ctx.strokeStyle = 'white'
      ctx.lineWidth = 2
      ctx.stroke()
    }
    for (const s of shapes) {
      if (outdoor) break
      const n = data.nodes[s.node],
        active = n && (n === from || n === to)
      const transfer =
        !all &&
        s.via &&
        route?.hops.some(({ a, b, e }) => e.via === s.via && (a.f === ids[0] || b.f === ids[0]))
      const points = s.p.map(xy),
        shape = new Path2D()
      for (const p of points) shape.lineTo(...p)
      shape.closePath()
      ctx.fillStyle = active
        ? n === from
          ? '#7ddcbc'
          : '#ffb7bc'
        : transfer
          ? '#93c4ff'
          : colors[s.kind] || '#e1e9e9'
      ctx.fill(shape)
      ctx.lineWidth = 1
      ctx.strokeStyle = '#7b9c995f'
      ctx.stroke(shape)
      if (n && !all) hits.push({ shape, n })
      if (!s.name || all) continue
      const number = /^\d+$/.test(s.name),
        facility = ['stair', 'toilet', 'elevator'].includes(s.kind)
      if (!active && !number && !facility && zoom < 1.85) continue
      const mid = (axis) =>
        (Math.min(...points.map((p) => p[axis])) + Math.max(...points.map((p) => p[axis]))) / 2
      const [x, y] = n ? xy(n.p) : [mid(0), mid(1)]
      const text = s.name
        .split(/[（/]/)[0]
        .replace('楼梯', '梯')
        .replace('侧电梯组', '电梯')
        .replace('教师休息室', '休息室')
      labels.push({
        text,
        x,
        y: y - (active ? 17 : transfer ? 6 : 0),
        priority: active || transfer ? 0 : number ? 1 : facility ? 2 : 3,
      })
    }
    for (const n of data.nodes) {
      if (!ids.includes(n.f) || n.kind !== 'exit') continue
      const [x, y] = xy(n.p)
      const shape = new Path2D()
      shape.arc(x, y, 10, 0, Math.PI * 2)
      if (!all) hits.push({ shape, n })
      if (!outdoor || route) dot([x, y], '#157567', 4)
      if (!all) labels.push({ text: n.name, x, y: y - 14, priority: 1 })
    }
    for (const { a, b, e } of route?.hops || []) {
      if (!ids.includes(a.f) || !ids.includes(b.f)) continue
      ctx.beginPath()
      ctx.moveTo(...xy(a.p))
      ctx.lineTo(...xy(b.p))
      ctx.setLineDash(e.kind === 'estimate' ? [7, 6] : [])
      ctx.strokeStyle = e.kind === 'estimate' ? '#c37823' : '#1169df'
      ctx.lineWidth = 4
      ctx.lineCap = 'round'
      ctx.stroke()
    }
    ctx.setLineDash([])
    for (const n of [from, to]) {
      if (n && ids.includes(n.f)) dot(xy(n.p), n === from ? '#098563' : '#dc445e', 7)
    }
    if (all)
      for (const f of ids) {
        const p = data.floors[f].flatMap((s) => s.p)
        const [x, y] = xy([0, 1].map((i) => p.reduce((sum, v) => sum + v[i], 0) / p.length))
        labels.push({
          text: data.buildings[f[0]].name,
          x,
          y: y - (outdoor && !route ? 0 : 23),
          priority: 0,
          id: f[0],
        })
      }
    ctx.textAlign = 'center'
    ctx.textBaseline = 'middle'
    ctx.lineJoin = 'round'
    for (const { text, x, y, priority, id } of labels.sort((a, b) => a.priority - b.priority)) {
      ctx.font = (priority < 2 ? 'bold ' : '') + (priority === 0 ? 14 : w < 570 ? 11 : 13) + 'px sans-serif'
      const half = ctx.measureText(text).width / 2 + 3
      if (occupied.some((o) => Math.abs(o.y - y) < 17 && Math.abs(o.x - x) < o.half + half)) continue
      occupied.push({ x, y, half })
      if (id) {
        const shape = new Path2D()
        shape.rect(x - half - 3, y - 15, half * 2 + 6, 30)
        hits.push({ shape, id })
      }
      ctx.strokeStyle = '#fffffff0'
      ctx.lineWidth = 3
      ctx.strokeText(text, x, y)
      ctx.fillStyle = priority < 2 ? '#133e3c' : '#476161'
      ctx.fillText(text, x, y)
    }
  }
  function move(factor, x = 0, y = 0) {
    zoom = Math.max(1, Math.min(9, zoom * factor))
    const [w, h] = size()
    const clamp = (v, limit) => Math.min(limit, Math.max(-limit, v))
    dx = clamp(dx + x, (w * (zoom - 1)) / 2)
    dy = clamp(dy + y, (h * (zoom - 1)) / 2)
    draw()
  }
  function reset() {
    zoom = 1
    dx = dy = 0
    draw()
  }
  const touches = new Map()
  let tap, distance
  canvas.onpointerdown = (e) => {
    canvas.setPointerCapture(e.pointerId)
    touches.set(e.pointerId, [e.offsetX, e.offsetY])
    tap = touches.size === 1 ? [e.offsetX, e.offsetY] : null
  }
  canvas.onpointermove = (e) => {
    const last = touches.get(e.pointerId)
    if (!last) return
    touches.set(e.pointerId, [e.offsetX, e.offsetY])
    if (tap && Math.hypot(tap[0] - e.offsetX, tap[1] - e.offsetY) > 5) tap = null
    if (touches.size === 2) {
      const [a, b] = touches.values(),
        next = Math.hypot(a[0] - b[0], a[1] - b[1])
      if (distance) move(next / distance)
      distance = next
    } else if (!tap) move(1, e.offsetX - last[0], e.offsetY - last[1])
  }
  canvas.onpointerup = canvas.onpointercancel = (e) => {
    touches.delete(e.pointerId)
    distance = 0
    if (tap && e.type === 'pointerup') {
      ctx.save()
      ctx.resetTransform()
      const hit = hits
        .slice()
        .reverse()
        .find((h) => ctx.isPointInPath(h.shape, e.offsetX, e.offsetY))
      ctx.restore()
      if (hit?.id) enterBuilding(hit.id)
      else if (hit) choose(hit.n)
    }
    tap = null
  }
  canvas.onwheel = (e) => {
    e.preventDefault()
    move(e.deltaY < 0 ? 1.15 : 1 / 1.15)
  }
  new ResizeObserver(draw).observe(canvas)
  return {
    reset,
    zoom: move,
    show(next) {
      const changed =
        state?.floor !== next.floor ||
        state?.building !== next.building ||
        state?.environment !== next.environment ||
        (next.building === 'all' && !!state?.route !== !!next.route)
      state = next
      if (changed) reset()
      else draw()
    },
  }
}
