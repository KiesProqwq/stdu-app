const compare = (x, y) => x.cost - y.cost || x.i - y.i

class MinHeap {
  items = []
  push(entry) {
    const q = this.items
    let i = q.length
    while (i && compare(entry, q[(i - 1) >> 1]) < 0) {
      q[i] = q[(i - 1) >> 1]
      i = (i - 1) >> 1
    }
    q[i] = entry
  }
  pop() {
    const q = this.items,
      first = q[0],
      entry = q.pop()
    if (q.length) {
      let i = 0
      while (2 * i + 1 < q.length) {
        let j = 2 * i + 1
        if (j + 1 < q.length && compare(q[j + 1], q[j]) < 0) j++
        if (compare(q[j], entry) >= 0) break
        q[i] = q[j]
        i = j
      }
      q[i] = entry
    }
    return first
  }
}

export function createRouter({ nodes, edges, buildings }) {
  const links = nodes.map(() => [])
  const places = nodes.filter((n) => n.id)
  const byId = new Map()
  nodes.forEach((n, i) => {
    n.i = i
    if (n.id) byId.set(n.id, n)
  })
  for (const e of edges) {
    links[e.a].push(e)
    links[e.b].push(e)
  }
  const floorName = (f) => buildings[f[0]].name + ' ' + f.slice(3) + ' 层'
  const title = (n) => floorName(n.f) + ' · ' + n.name + (n.inferred ? '（推定）' : '')
  function search(query) {
    const q = query
      .trim()
      .replace(/\s+/g, '')
      .replace(
        /^(?:校本部|本部)?(?:基础(?:教学楼|楼|教)|基教楼?|第?([一二12])教(?:学楼|楼)?)[-—]?/,
        (_, num) => (!num ? 'A' : '一1'.includes(num) ? 'B' : 'C'),
      )
      .replace(/(\d{3})(?:教室|室)$/, '$1')
      .toLowerCase()
    return places.filter((n) => {
      const b = buildings[n.f[0]].name
      const kind = { toilet: '卫生间 厕所 洗手间 wc', classroom: '教室', exit: '入口 出口 大门' }[n.kind]
      if (/^[abc]$/.test(q)) return n.f[0].toLowerCase() === q
      return [
        n.id,
        n.fn,
        n.name,
        kind,
        n.f[0] + n.name,
        b + n.name,
        b + n.f.slice(3) + '层',
        n.f.slice(3) + 'F',
      ]
        .join(' ')
        .toLowerCase()
        .includes(q)
    })
  }
  function solve(from, to, mode = 'fastest', signage = true, facility = '') {
    const start = byId.get(from),
      end = byId.get(to)
    if (!start || (!end && !facility)) return null
    const via = signage && mode !== 'step_free' && end?.via
    const costs = new Float64Array(nodes.length).fill(Infinity)
    const prev = [],
      queue = new MinHeap()
    costs[start.i] = 0
    queue.push({ i: start.i, cost: 0 })
    while (queue.items.length) {
      const { i, cost } = queue.pop()
      if (cost > costs[i]) continue
      if (i === end?.i || (facility && i !== start.i && nodes[i].kind === facility)) {
        if (facility) return nodes[i]
        const hops = []
        for (let j = i; j !== start.i; j = prev[j].a.i) hops.push(prev[j])
        return describe(start, end, hops.reverse(), via)
      }
      for (const e of links[i]) {
        const j = i === e.a ? e.b : e.a
        if (e.kind === 'estimate' && nodes[j].f[0] !== end?.f[0]) continue
        if (mode === 'step_free' && e.kind === 'stair') continue
        if (via && e.via && nodes[j].f === end.f && e.via !== via) continue
        const seconds = i === e.a ? e.s : (e.back ?? e.s)
        const next = cost + seconds + (mode === 'fewer_stairs' && e.kind === 'stair' ? 90 : 0)
        if (next < costs[j]) {
          costs[j] = next
          prev[j] = { a: nodes[i], b: nodes[j], e, seconds }
          queue.push({ i: j, cost: next })
        }
      }
    }
    return null
  }

  function describe(start, end, hops, via) {
    const vertical = hops.filter((h) => h.e.via),
      steps = [],
      hints = []
    const entry = vertical
      .slice()
      .reverse()
      .find((h) => h.b.f === end.f)
    const level = (n) => Number(n.f.slice(3))
    if (via && entry)
      hints.push(
        '现场指示：前往 ' +
          end.name +
          ' 请经 ' +
          level(entry.a) +
          ' 层 ' +
          entry.e.name +
          (level(entry.b) > level(entry.a) ? '上行' : '下行'),
      )
    let walk = 0
    for (let i = 0; i < hops.length; ) {
      const h = hops[i++],
        { a, b, e } = h
      if (e.kind === 'estimate') {
        steps.push({ f: a.f, text: '步行 ' + Math.round(walk) + ' 米，从' + title(a) + '出楼' })
        steps.push({ f: 'all', text: '前往' + title(b) + '，室外估算 ' + Math.round(e.m) + ' 米' })
        hints.push('室外仅估算距离，无实测路网，请按现场道路通行')
      } else if (e.via) {
        let last = b
        while (hops[i]?.e.via === e.via && level(hops[i].b) > level(last) === level(b) > level(a)) {
          last = hops[i++].b
        }
        if (start.f === end.f && h === vertical[0]) {
          hints.push(level(start) + ' 层南侧东西不连通，需经 ' + level(last) + ' 层绕行')
        }
        const name = e.name.replace(/^[ABC]-S/, '楼梯')
        steps.push({
          f: a.f,
          text:
            floorName(a.f) +
            ' · 步行 ' +
            Math.round(walk) +
            ' 米，经' +
            name +
            (level(last) > level(a) ? '上至 ' : '下至 ') +
            level(last) +
            ' 层',
        })
      } else {
        walk += e.m
        continue
      }
      walk = 0
    }
    steps.push({
      f: end.f,
      text: hops.length ? '步行 ' + Math.round(walk) + ' 米，到达' + title(end) : '起点与终点相同',
    })
    return {
      hops,
      steps,
      hints,
      levels: vertical.length,
      m: hops.reduce((t, h) => t + h.e.m, 0),
      s: hops.reduce((t, h) => t + h.seconds, 0),
    }
  }
  return { solve, search, places, floorName, title, byId }
}
