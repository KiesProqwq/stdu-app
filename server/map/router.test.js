import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRouter } from './router.js'

const read = (file) => JSON.parse(readFileSync(new URL('../../app/src/' + file, import.meta.url)))
const data = read('main/assets/campus_map.json')
const router = createRouter(data)

test('outdoor layer has separate, attributed building footprints and finite local geometry', () => {
  const outdoor = JSON.parse(readFileSync(new URL('./outdoor.json', import.meta.url)))
  assert.equal(outdoor.provenance.license, 'ODbL-1.0')
  assert.equal(outdoor.provenance.use, 'scenery_only')
  assert.match(outdoor.attribution, /OpenStreetMap/)
  assert.deepEqual(
    Object.values(data.buildings).map((b) => b.name),
    ['基础教学楼', '一教', '二教'],
  )
  const detailed = Object.values(data.buildings).map((b) => b.ring)
  const rings = outdoor.context_buildings.map((b) => b.footprint)
  assert.ok(rings.length >= 35)
  assert.ok(outdoor.ways.length >= 80)
  assert.ok(outdoor.areas.some((a) => a.kind === 'lawn'))
  assert.ok(outdoor.areas.some((a) => a.kind === 'sports'))
  for (const coords of [
    outdoor.boundary,
    ...detailed,
    ...rings,
    ...outdoor.areas.map((a) => a.polygon),
    ...outdoor.ways.map((w) => w.coords),
  ]) {
    assert.ok(coords.length >= 2)
    for (const [x, y] of coords)
      assert.ok(Number.isFinite(x) && Number.isFinite(y) && Math.max(Math.abs(x), Math.abs(y)) < 1000)
  }
  const center = (p) =>
    [0, 1].map((i) => (Math.min(...p.map((q) => q[i])) + Math.max(...p.map((q) => q[i]))) / 2)
  for (const [x, y] of detailed.map(center)) {
    assert.ok(rings.map(center).every(([u, v]) => Math.hypot(x - u, y - v) > 15))
  }
})

test('matches the 240 campus-twin reference routes including signage and detours', () => {
  const cases = read('test/resources/campus_routes.json')
  assert.equal(cases.length, 240)
  for (const c of cases) {
    const r = router.solve(c.src, c.dst, 'fastest', c.signs)
    assert.ok(Math.abs(c.m - r.m) < 0.05 && Math.abs(c.s - r.s) < 0.15, JSON.stringify(c))
    assert.equal(r.levels, c.levels)
    assert.deepEqual(r.hints, c.hints)
  }
})
test('room numbers, step-free constraints, nearby facilities and cross-building estimates', () => {
  assert.equal(router.search('第二教学楼301')[0].id, 'C-F3-R01')
  assert.equal(router.search('一教201')[0].id, 'B-F2-R01')
  assert.equal(router.search('基础楼101')[0].inferred, true)
  assert.equal(router.search('基础教学楼 405室')[0].id, 'A-F4-R05')
  assert.equal(router.search('第三教学楼301').length, 0)
  assert.equal(router.solve('B-F1-R01', 'B-F2-R01', 'step_free'), null)
  assert.equal(router.solve('C-F3-R02', '', 'fastest', false, 'elevator'), null)
  assert.equal(router.solve('C-F3-R02', '', 'fastest', false, 'toilet').f, 'C-F3')
  const r = router.solve('A-F1-ENTS', 'A-F6-R16', 'step_free')
  assert.ok(r.hops.some((h) => h.e.kind === 'elevator') && !r.hops.some((h) => h.e.kind === 'stair'))
  assert.ok(router.solve('A-F2-R01', 'C-F3-R02').hints.some((h) => h.includes('估算')))
  assert.equal(router.solve('A-F1-ENTS', 'A-F1-ENTS').s, 0)
  assert.equal(router.solve('unknown', 'A-F1-ENTS'), null)
})
