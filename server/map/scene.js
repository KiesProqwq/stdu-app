import * as T from './three.js'
import { OrbitControls } from './OrbitControls.js'
import { GLTFLoader } from './GLTFLoader.js'
import { DRACOLoader } from './DRACOLoader.js'

const presets = {
  fast: { ratio: 1, shadow: 1024, aniso: 2, pixels: 1800000 },
  hd: { ratio: 1.75, shadow: 2048, aniso: 8, pixels: 3600000 },
  ultra: { ratio: 2, shadow: 4096, aniso: 16, pixels: 4800000 },
}
const CAMPUS_LAT = 38.08
const CAMPUS_LON = 114.51
const CANONICAL_SUN = new T.Vector3(0.555, 0.743, 0.374).normalize()
const MOON_DIR = new T.Vector3(-0.42, 0.72, 0.55).normalize()
const FALLBACK_SUN = new T.Vector3(-0.53, 1, 0.42).normalize()
const INDOOR_SUN = new T.Vector3(0.68, 0.56, 0.46).normalize()

function smoothstep(edge0, edge1, x) {
  const t = T.MathUtils.clamp((x - edge0) / (edge1 - edge0), 0, 1)
  return t * t * (3 - 2 * t)
}
function mixHex(a, b, t) {
  return new T.Color(a).lerp(new T.Color(b), t)
}
function computeSolarMood(timeMode = 'auto', now = new Date()) {
  const mode = String(timeMode || 'auto').toLowerCase()
  if (mode === 'day') {
    return buildMood(48, 143, CANONICAL_SUN.clone(), 'day')
  }
  const presetHour = { dawn: 6.45, dusk: 18.08, night: 21.5 }[mode]
  const useEquinox = presetHour != null
  let hour
  if (useEquinox) {
    hour = presetHour
  } else if (mode === 'auto') {
    hour = now.getHours() + now.getMinutes() / 60 + now.getSeconds() / 3600
  } else {
    const parsed = Number(mode)
    hour = Number.isFinite(parsed) ? T.MathUtils.clamp(parsed, 0, 24) : now.getHours() + now.getMinutes() / 60
  }
  const dayOfYear = useEquinox
    ? 81
    : Math.floor((now - new Date(now.getFullYear(), 0, 0)) / 86400000)
  const tzHours = useEquinox ? 8 : -now.getTimezoneOffset() / 60
  const lonOffsetH = ((CAMPUS_LON - tzHours * 15) * 4) / 60
  const rad = Math.PI / 180
  const decl = 23.44 * rad * Math.sin(((2 * Math.PI) / 365) * (dayOfYear - 81))
  const lat = CAMPUS_LAT * rad
  const solarHour = hour + lonOffsetH
  const ha = (solarHour - 12) * 15 * rad
  const sinEl = T.MathUtils.clamp(
    Math.sin(lat) * Math.sin(decl) + Math.cos(lat) * Math.cos(decl) * Math.cos(ha),
    -1,
    1,
  )
  const elRad = Math.asin(sinEl)
  const elDeg = elRad / rad
  const cosEl = Math.max(1e-4, Math.cos(elRad))
  const cosAz = T.MathUtils.clamp(
    (Math.sin(decl) - Math.sin(lat) * sinEl) / (Math.cos(lat) * cosEl),
    -1,
    1,
  )
  let azDeg = Math.acos(cosAz) / rad
  if (ha > 0) azDeg = 360 - azDeg
  const azRad = azDeg * rad
  const rawSun = new T.Vector3(
    Math.cos(elRad) * Math.sin(azRad),
    Math.max(0.16, sinEl),
    -Math.cos(elRad) * Math.cos(azRad),
  ).normalize()
  const moonMix = 1 - smoothstep(-8, -1, elDeg)
  const dir = rawSun.clone().lerp(MOON_DIR, moonMix).normalize()
  const forcedPhase = mode === 'dawn' || mode === 'dusk' || mode === 'night' ? mode : null
  return buildMood(elDeg, azDeg, dir, forcedPhase)
}

function buildMood(elDeg, azDeg, lightDir, forcedPhase) {
  const isMorning = azDeg < 180
  const dayWeight = smoothstep(2, 18, elDeg)
  const nightGlow = 1 - smoothstep(-6, 6, elDeg)
  const twilight = smoothstep(-10, 2, elDeg) * (1 - smoothstep(4, 20, elDeg))
  const phase = forcedPhase || (elDeg < -4.5 ? 'night' : elDeg < 14 ? (isMorning ? 'dawn' : 'dusk') : 'day')
  const twSun = isMorning ? '#ffbc82' : '#ff914d'
  const twHemiSky = isMorning ? '#b8c8e2' : '#7d7ba8'
  const twHemiGround = isMorning ? '#68746a' : '#4f4c59'
  const twFog = isMorning ? '#e2cabd' : '#b78d86'
  const sunColor = mixHex('#7aa8f0', '#fff6ea', dayWeight).lerp(new T.Color(twSun), twilight * 0.92)
  const hemiSky = mixHex('#233c66', '#c4d6e8', dayWeight).lerp(new T.Color(twHemiSky), twilight * 0.78)
  const hemiGround = mixHex('#141e30', '#788967', dayWeight).lerp(new T.Color(twHemiGround), twilight * 0.75)
  const fogColor = mixHex('#101d32', '#d7e7f0', dayWeight).lerp(new T.Color(twFog), twilight * 0.85)
  const sunIntensity =
    T.MathUtils.lerp(1.12, 3.04, dayWeight) + twilight * (isMorning ? 0.55 : 0.72) * (1 - dayWeight)
  const sunIntensityNoSky =
    T.MathUtils.lerp(1.02, 2.05, dayWeight) + twilight * 0.35 * (1 - dayWeight)
  const hemiIntensity = T.MathUtils.lerp(0.98, 0.58, dayWeight) + twilight * 0.14
  const hemiIntensityNoSky = T.MathUtils.lerp(0.96, 1.92, dayWeight)
  const envIntensity = T.MathUtils.lerp(0.36, 0.95, dayWeight) + twilight * 0.18
  const surround = mixHex('#121c2e', '#d1dbd5', dayWeight)
    .lerp(new T.Color(isMorning ? '#d8d2cc' : '#9f949a'), twilight * 0.7)
    .getStyle()
  const avenue = mixHex('#1a2840', '#c0cbc7', dayWeight)
    .lerp(new T.Color(isMorning ? '#c5bfba' : '#89818b'), twilight * 0.7)
    .getStyle()
  const skyline = mixHex('#1d2b44', '#c8d6d9', dayWeight)
    .lerp(new T.Color(isMorning ? '#cdc7c6' : '#8d8797'), twilight * 0.7)
    .getStyle()
  const skylineRoof = mixHex('#283956', '#edf3f3', dayWeight)
    .lerp(new T.Color(isMorning ? '#e5ddd5' : '#aba1aa'), twilight * 0.7)
    .getStyle()
  const outerFade = mixHex('#22332c', '#7c9665', dayWeight)
    .lerp(new T.Color(isMorning ? '#8a9168' : '#736c58'), twilight * 0.65)
    .getStyle()
  const skyZenith = mixHex('#060f21', '#5a97d4', dayWeight)
    .lerp(new T.Color(isMorning ? '#496a9a' : '#2a3c6b'), twilight * 0.85)
    .getStyle()
  const skyMid = mixHex('#10203a', '#9fc9ea', dayWeight)
    .lerp(new T.Color(isMorning ? '#b8949a' : '#8d5d73'), twilight * 0.85)
    .getStyle()
  const skyHorizon = mixHex('#1a2d49', '#d7e7f0', dayWeight)
    .lerp(new T.Color(isMorning ? '#f3c196' : '#e88b58'), twilight * 0.92)
    .getStyle()
  const skyGround = mixHex('#0c1526', '#7b8a78', dayWeight)
    .lerp(new T.Color(isMorning ? '#5c5856' : '#3a3340'), twilight * 0.7)
    .getStyle()
  const glowColor = isMorning ? '255,204,142' : '255,148,78'
  const rad = Math.PI / 180
  const skySunDir = new T.Vector3(
    Math.cos(elDeg * rad) * Math.sin(azDeg * rad),
    Math.sin(elDeg * rad),
    -Math.cos(elDeg * rad) * Math.cos(azDeg * rad),
  ).normalize()
  return {
    phase,
    elDeg,
    azDeg,
    dayWeight,
    nightGlow,
    twilight,
    lightDir,
    skySunDir,
    sunColor,
    sunIntensity,
    sunIntensityNoSky,
    hemiSky,
    hemiGround,
    hemiIntensity,
    hemiIntensityNoSky,
    envIntensity,
    fogColor,
    skyZenith,
    skyMid,
    skyHorizon,
    skyGround,
    glowColor,
    landscape: { nightGlow, surround, avenue, skyline, skylineRoof, outerFade },
    key: `${phase}:${Math.round(elDeg * 2)}:${Math.round(azDeg / 4)}`,
  }
}

function createSkyTexture(mood) {
  const w = 512,
    h = 256
  const cv = document.createElement('canvas')
  cv.width = w
  cv.height = h
  const ctx = cv.getContext('2d')
  const grad = ctx.createLinearGradient(0, 0, 0, h)
  grad.addColorStop(0, mood.skyZenith)
  grad.addColorStop(0.32, mood.skyMid)
  grad.addColorStop(0.5, mood.skyHorizon)
  grad.addColorStop(0.56, mood.skyGround)
  grad.addColorStop(1, mood.skyGround)
  ctx.fillStyle = grad
  ctx.fillRect(0, 0, w, h)
  const dir = mood.nightGlow > 0.75 ? MOON_DIR : mood.skySunDir
  const u = (Math.atan2(dir.z, dir.x) / (2 * Math.PI) + 0.5) % 1
  const v = 0.5 - Math.asin(T.MathUtils.clamp(dir.y, -1, 1)) / Math.PI
  const gx = u * w
  const gy = v * h
  if (mood.twilight > 0.05) {
    const r = w * (0.24 + mood.twilight * 0.14)
    for (const ox of [-w, 0, w]) {
      const sunG = ctx.createRadialGradient(gx + ox, gy, 2, gx + ox, gy, r)
      sunG.addColorStop(0, `rgba(255,244,218,${(0.78 * mood.twilight).toFixed(3)})`)
      sunG.addColorStop(0.22, `rgba(${mood.glowColor},${(0.5 * mood.twilight).toFixed(3)})`)
      sunG.addColorStop(0.6, `rgba(${mood.glowColor},${(0.16 * mood.twilight).toFixed(3)})`)
      sunG.addColorStop(1, `rgba(${mood.glowColor},0)`)
      ctx.fillStyle = sunG
      ctx.fillRect(0, 0, w, h * 0.58)
    }
  }
  if (mood.nightGlow > 0.25) {
    const starAlpha = (mood.nightGlow - 0.25) / 0.75
    for (const ox of [-w, 0, w]) {
      const moonG = ctx.createRadialGradient(gx + ox, gy, 1, gx + ox, gy, 42)
      moonG.addColorStop(0, `rgba(225,238,255,${(0.65 * starAlpha).toFixed(3)})`)
      moonG.addColorStop(0.3, `rgba(148,186,245,${(0.22 * starAlpha).toFixed(3)})`)
      moonG.addColorStop(1, 'rgba(148,186,245,0)')
      ctx.fillStyle = moonG
      ctx.fillRect(0, 0, w, h * 0.55)
    }
    let s = 1337
    const rnd = () => {
      s = (s * 1664525 + 1013904223) >>> 0
      return s / 4294967296
    }
    for (let i = 0; i < 180; i++) {
      const sx = rnd() * w
      const sy = rnd() * h * 0.43
      const sr = rnd() < 0.15 ? 1.35 : 0.8
      const sa = starAlpha * (0.28 + rnd() * 0.68) * (1 - sy / (h * 0.46))
      ctx.fillStyle = `rgba(225,238,255,${sa.toFixed(3)})`
      ctx.beginPath()
      ctx.arc(sx, sy, sr, 0, Math.PI * 2)
      ctx.fill()
    }
  }
  const texOut = new T.CanvasTexture(cv)
  texOut.colorSpace = T.SRGBColorSpace
  texOut.mapping = T.EquirectangularReflectionMapping
  return texOut
}

function qualityError(quality, cause) {
  return Object.assign(new Error('Failed to load ' + quality, { cause }), { quality })
}
function shortRoomLabel(name) {
  return name
    .split(/[（/]/)[0]
    .replace('楼梯', '梯')
    .replace('侧电梯组', '电梯')
    .replace('教师休息室', '休息室')
}

export function createScene(viewport, data, lost, selectBuilding, downgrade, hooks = {}) {
  const renderer = new T.WebGLRenderer({ alpha: true, antialias: true, powerPreference: 'high-performance' })
  const canvas = renderer.domElement
  canvas.setAttribute('aria-label', '校本部三维地图')
  canvas.addEventListener('webglcontextlost', lost)
  viewport.append(canvas)
  const roomLayer = document.createElement('div')
  roomLayer.className = 'room-tags'
  roomLayer.hidden = true
  viewport.append(roomLayer)
  const tagById = new Map()
  const tags = Object.entries(data.buildings).map(([id, building]) => {
    const label = document.createElement('button')
    label.textContent = building.name
    label.className = 'building-tag'
    label.hidden = true
    label.onclick = () => selectBuilding(id)
    viewport.append(label)
    const entry = { id, label, position: new T.Vector3(), half: 0, ready: false }
    tagById.set(id, entry)
    return entry
  })
  renderer.shadowMap.enabled = true
  renderer.shadowMap.type = T.PCFSoftShadowMap
  renderer.shadowMap.autoUpdate = false
  const scene = new T.Scene(),
    camera = new T.PerspectiveCamera(38, 1, 0.8, 6500)
  const controls = new OrbitControls(camera, canvas)
  controls.minDistance = 5
  controls.maxDistance = 3600
  controls.screenSpacePanning = true
  const hemi = new T.HemisphereLight(0xf5fbff, 0xc6cfdc, 1.92)
  const sun = new T.DirectionalLight(0xfff5e2, 2.05)
  sun.castShadow = true
  sun.shadow.mapSize.set(2048, 2048)
  sun.shadow.bias = -0.00015
  sun.shadow.normalBias = 0.06
  const shadow = new T.Mesh(
    new T.PlaneGeometry(1200, 1200),
    new T.ShadowMaterial({ opacity: 0.15, color: 0x213d41 }),
  )
  shadow.rotation.x = -Math.PI / 2
  shadow.receiveShadow = true
  scene.add(sun, sun.target, hemi, shadow)
  const decoder = new DRACOLoader().setDecoderPath(new URL('./', import.meta.url).href)
  decoder.setDecoderConfig({ type: 'wasm' })
  decoder.setWorkerLimit(2)
  const loader = new GLTFLoader().setDRACOLoader(decoder)
  const floatColor = renderer.extensions.has('EXT_color_buffer_float')
  let kitRequest,
    kitValue = null,
    skyRequest,
    skyValue = null,
    skyDone = false,
    skyWarned = false,
    postRequest,
    postModule = null,
    effects = null
  function detailKit() {
    kitRequest ??= import('./detail.js')
      .then((m) => m.detailKit(renderer, new GLTFLoader().setDRACOLoader(decoder)))
      .then((kit) => {
        kitValue = kit
        return kit
      })
      .catch((err) => {
        kitRequest = null
        throw err
      })
    return kitRequest
  }
  function daylight() {
    if (!floatColor) {
      skyDone = true
      return Promise.resolve(null)
    }
    skyRequest ??= import('./detail.js')
      .then((m) => m.daylight())
      .then((sky) => {
        skyValue = sky
        skyDone = true
        return sky
      })
      .catch((err) => {
        console.warn('HDR sky unavailable', err)
        skyDone = true
        return null
      })
    return skyRequest
  }
  function cinematic() {
    if (!floatColor) return Promise.reject(qualityError('ultra', new Error('Floating-point color buffers unavailable')))
    postRequest ??= import('./cinematic.js')
      .then((m) => {
        postModule = m
        return m
      })
      .catch((error) => {
        postRequest = null
        throw qualityError('ultra', error)
      })
    return postRequest
  }
  const detailedRoots = new Set()
  const readyRoots = new Map()
  const baseEmissive = new WeakMap()
  const cache = new Map(),
    models = new T.Group(),
    paths = new T.Group()
  scene.add(models, paths)
  const haze = new T.Fog(0xd7e7f0, 400, 1200)
  let campus = null,
    campusRequest = null,
    setLighting = null,
    mood = computeSolarMood('auto'),
    dynamicSky = null,
    dynamicSkyKey = ''
  async function surroundings() {
    campusRequest ??= (async () => {
      if (!data.outdoor && hooks.ensureOutdoor) await hooks.ensureOutdoor()
      if (!data.outdoor) throw new Error('Missing campus environment')
      const m = await import('./landscape.js')
      const terrain = await m.landscape(data.outdoor, data.buildings)
      campus = terrain.root
      setLighting = terrain.setLighting
      campus.visible = false
      scene.add(campus)
      return terrain
    })().catch((err) => {
      campusRequest = null
      throw err
    })
    return campusRequest
  }
  let drawId = 0,
    generation = 0,
    state,
    bounds,
    roomTags = [],
    roomKey = ''
  const proj = new T.Vector3()

  function syncRoomTags(next) {
    const showRooms = next.building !== 'all' && next.floor > 0
    if (!showRooms) {
      roomLayer.hidden = true
      return
    }
    const floorId = next.building + '-F' + next.floor
    const viaSet = new Set()
    for (const { a, b, e } of next.route?.hops || []) {
      if (e.via && (a.f === floorId || b.f === floorId)) viaSet.add(e.via)
    }
    const key = [floorId, next.from?.id || '', next.to?.id || '', [...viaSet].sort().join(',')].join('|')
    if (key === roomKey) {
      roomLayer.hidden = false
      return
    }
    roomKey = key
    roomLayer.replaceChildren()
    roomTags = []
    const shapes = data.floors[floorId] || []
    let floorY = (next.floor - 1) * 3.8
    for (const n of data.nodes) {
      if (n.f === floorId) {
        floorY = n.p[2]
        break
      }
    }
    const items = []
    for (const s of shapes) {
      if (!s.name || s.kind === 'corridor') continue
      const n = s.node != null ? data.nodes[s.node] : null
      const active = Boolean(n && (n === next.from || n === next.to))
      const transfer = Boolean(s.via && viaSet.has(s.via))
      let cx, cy
      if (n) {
        cx = n.p[0]
        cy = n.p[1]
      } else {
        let minX = Infinity,
          maxX = -Infinity,
          minY = Infinity,
          maxY = -Infinity
        for (const [x, y] of s.p) {
          if (x < minX) minX = x
          if (x > maxX) maxX = x
          if (y < minY) minY = y
          if (y > maxY) maxY = y
        }
        cx = (minX + maxX) / 2
        cy = (minY + maxY) / 2
      }
      const isNumber = /^\d+$/.test(s.name)
      const isFacility = ['stair', 'toilet', 'elevator'].includes(s.kind)
      const priority = active || transfer ? 0 : isNumber ? 1 : isFacility ? 2 : 3
      const role = active
        ? n === next.from
          ? 'is-from'
          : 'is-to'
        : transfer
          ? 'is-via'
          : isNumber
            ? 'is-room'
            : isFacility
              ? 'is-facility'
              : 'is-other'
      items.push({
        text: shortRoomLabel(s.name),
        role,
        priority,
        position: new T.Vector3(cx, floorY + (active ? 2.8 : 2.1), -cy),
      })
    }
    for (const n of data.nodes) {
      if (n.f !== floorId || n.kind !== 'exit') continue
      const active = n === next.from || n === next.to
      items.push({
        text: n.name,
        role: active ? (n === next.from ? 'is-from' : 'is-to') : 'is-exit',
        priority: active ? 0 : 1,
        position: new T.Vector3(n.p[0], n.p[2] + 2.4, -n.p[1]),
      })
    }
    items.sort((a, b) => a.priority - b.priority)
    roomLayer.hidden = false
    const frag = document.createDocumentFragment()
    for (const item of items) {
      const el = document.createElement('span')
      el.className = 'room-tag ' + item.role
      el.textContent = item.text
      frag.append(el)
      item.el = el
      roomTags.push(item)
    }
    roomLayer.append(frag)
    for (const item of roomTags) {
      item.hw = item.el.offsetWidth / 2
      item.hh = item.el.offsetHeight / 2
      item.el.hidden = true
    }
  }

  function render() {
    if (canvas.hidden || drawId) return
    drawId = requestAnimationFrame(() => {
      drawId = 0
      if (canvas.hidden) return
      if (!state) return
      const distance = camera.position.distanceTo(controls.target)
      const near = Math.max(0.3, (distance - 360) * 0.1)
      if (camera.near !== near) {
        camera.near = near
        camera.updateProjectionMatrix()
      }
      haze.near = distance + 115
      haze.far = distance + 960
      if (effects) {
        try {
          effects.render(0)
        } catch (error) {
          renderer.setRenderTarget(null)
          downgrade(error, 'ultra')
          return
        }
      } else renderer.render(scene, camera)
      const vw = viewport.clientWidth,
        vh = viewport.clientHeight
      const overview = state.building === 'all'
      const placed = []
      for (const item of tags) {
        const { label, position } = item
        if (!overview || !item.ready) {
          label.hidden = true
          continue
        }
        proj.copy(position).project(camera)
        if (proj.z > 1 || proj.z < -1 || Math.abs(proj.x) > 1 || Math.abs(proj.y) > 1) {
          label.hidden = true
          continue
        }
        label.hidden = false
        if (!item.half) item.half = label.offsetWidth / 2
        const anchor = ((1 + proj.x) * vw) / 2
        let x = anchor
        let y = ((1 - proj.y) * vh) / 2 - 5
        const half = item.half
        for (const prev of placed) {
          const gap = prev.half + half + 3 - Math.abs(prev.x - x)
          if (gap <= 0 || Math.abs(prev.y - y) >= 36) continue
          if (gap <= half - 8) x += (x < prev.x ? -1 : 1) * gap
          else y = prev.y - 37
        }
        placed.push({ x, y, half })
        label.style.setProperty('--tip', anchor - x + 'px')
        label.style.left = x + 'px'
        label.style.top = y + 'px'
      }
      if (!overview && state.floor > 0 && roomTags.length) {
        roomLayer.hidden = false
        const occupied = []
        for (const tag of roomTags) {
          proj.copy(tag.position).project(camera)
          if (proj.z > 1 || proj.z < -1 || Math.abs(proj.x) > 0.98 || Math.abs(proj.y) > 0.98) {
            tag.el.hidden = true
            continue
          }
          const x = ((1 + proj.x) * vw) / 2
          const y = ((1 - proj.y) * vh) / 2
          if (x < 18 || x > vw - 18 || y < 56 || y > vh - 46) {
            tag.el.hidden = true
            continue
          }
          if (
            occupied.some(
              (o) => Math.abs(o.x - x) < o.hw + tag.hw + 5 && Math.abs(o.y - y) < o.hh + tag.hh + 4,
            )
          ) {
            tag.el.hidden = true
            continue
          }
          occupied.push({ x, y, hw: tag.hw, hh: tag.hh })
          tag.el.hidden = false
          tag.el.style.transform = `translate3d(${x.toFixed(1)}px,${y.toFixed(1)}px,0) translate(-50%,-50%)`
        }
      } else {
        roomLayer.hidden = true
      }
    })
  }
  controls.addEventListener('change', render)

  function model(b, kit) {
    const key = b + (kit ? '.glb' : '-lite.glb')
    if (cache.has(key)) return cache.get(key)
    const url = new URL(key, import.meta.url).href
    const loading = (kit ? kit.load(url) : loader.loadAsync(url).then((gltf) => gltf.scene))
      .then((root) => {
        if (kit) detailedRoots.add(root)
        const { origin, angle } = data.buildings[b]
        root.position.set(origin[0], 0, -origin[1])
        root.rotation.y = angle
        root.traverse((obj) => {
          if (obj.isMesh) {
            obj.castShadow = !obj.material.transparent
            obj.receiveShadow = true
            obj.geometry.computeBoundingBox()
          }
        })
        readyRoots.set(key, root)
        return root
      })
      .catch((error) => {
        cache.delete(key)
        throw error
      })
    cache.set(key, loading)
    return loading
  }

  async function loadModels(buildings, quality) {
    try {
      const kit = quality === 'fast' ? null : await detailKit()
      const loaded = await Promise.all(buildings.map((b) => model(b, kit)))
      return { kit, loaded }
    } catch (error) {
      if (quality !== 'fast') throw qualityError(quality, error)
      throw error
    }
  }

  function resizeBuffers(w, h) {
    if (!w || !h) return
    const preset = presets[state.quality]
    const target = state.quality === 'ultra' ? Math.max(1.5, devicePixelRatio) : devicePixelRatio
    const ratio = Math.min(target, preset.ratio, Math.sqrt(preset.pixels / (w * h)))
    if (renderer.getPixelRatio() !== ratio) renderer.setPixelRatio(ratio)
    renderer.setSize(w, h, false)
    effects?.setSize(w, h, false)
  }

  function applyAnisotropy(root, level, onMesh) {
    const materials = new Set()
    root.traverse((obj) => {
      if (!obj.isMesh) return
      onMesh?.(obj)
      materials.add(obj.material)
    })
    for (const mat of materials)
      for (const value of Object.values(mat)) {
        if (value?.isTexture && value.anisotropy !== level) {
          value.anisotropy = level
          value.needsUpdate = true
        }
      }
  }

  function applyHeroNightGlow(root, nightGlow) {
    const seen = new Set()
    root.traverse((obj) => {
      if (!obj.isMesh || !obj.material || seen.has(obj.material)) return
      const mat = obj.material
      seen.add(mat)
      if (!mat.emissive) return
      const name = mat.name || ''
      const isLamp = name === 'M_lamp' || name === 'lamp'
      const isGlass = name.startsWith('M_glass') || name.includes('glass')
      if (!isLamp && !isGlass) return
      if (!baseEmissive.has(mat)) {
        baseEmissive.set(mat, {
          color: mat.emissive.clone(),
          intensity: mat.emissiveIntensity ?? 1,
        })
      }
      if (nightGlow <= 0.01) {
        const orig = baseEmissive.get(mat)
        mat.emissive.copy(orig.color)
        mat.emissiveIntensity = orig.intensity
      } else if (isLamp) {
        mat.emissive.set('#ffe5b0')
        mat.emissiveIntensity = nightGlow * 1.5
      } else {
        mat.emissive.set('#d89c52')
        mat.emissiveIntensity = nightGlow * 0.44
      }
    })
  }

  function resolveSky(next, hdrSky) {
    if (mood.dayWeight >= 0.92) {
      if (dynamicSky) {
        dynamicSky.dispose()
        dynamicSky = null
        dynamicSkyKey = ''
      }
      return { bg: next.environment ? hdrSky : null, env: hdrSky }
    }
    if (dynamicSkyKey !== mood.key || !dynamicSky) {
      dynamicSky?.dispose()
      dynamicSky = createSkyTexture(mood)
      dynamicSkyKey = mood.key
    }
    return {
      bg: next.environment ? dynamicSky : null,
      env: hdrSky ? dynamicSky : null,
    }
  }

  function applyLighting(next, hdrSky, useComposer) {
    const indoor = Boolean(next.floor)
    const { bg, env } = resolveSky(next, hdrSky)
    const hasEnv = Boolean(env)
    const night = mood.nightGlow
    scene.background = bg
    scene.environment = env
    scene.backgroundIntensity = mood.dayWeight >= 0.92 ? 0.96 : 1
    haze.color.copy(mood.fogColor)
    if (indoor) {
      // Keep indoor single-floor views balanced during day and warmly lit for legibility at night.
      scene.environmentIntensity = T.MathUtils.lerp(0.44, 0.28, night)
      sun.color.copy(mixHex('#fff6ea', '#ffe4bc', night))
      sun.intensity = hasEnv ? T.MathUtils.lerp(1.55, 1.38, night) : T.MathUtils.lerp(1.35, 1.28, night)
      sun.shadow.intensity = hasEnv ? T.MathUtils.lerp(0.94, 0.72, night) : 0.85
      sun.shadow.bias = -0.00025
      sun.shadow.normalBias = 0.025
      hemi.color.copy(mixHex(hasEnv ? '#c4d6e8' : '#f5fbff', '#7d92b0', night))
      hemi.groundColor.copy(mixHex(hasEnv ? '#56645c' : '#9aa5ad', '#3b3e47', night))
      hemi.intensity = hasEnv ? T.MathUtils.lerp(0.36, 0.64, night) : T.MathUtils.lerp(1.15, 0.95, night)
      renderer.toneMappingExposure = T.MathUtils.lerp(0.86, 0.92, night)
    } else {
      scene.environmentIntensity = mood.envIntensity
      sun.color.copy(mood.sunColor)
      sun.intensity = hasEnv ? mood.sunIntensity : mood.sunIntensityNoSky
      sun.shadow.intensity = hasEnv ? T.MathUtils.lerp(0.87, 0.72, night) : 0.9
      sun.shadow.bias = -0.00015
      sun.shadow.normalBias = 0.06
      hemi.color.copy(hasEnv ? mood.hemiSky : mixHex('#29426c', '#f5fbff', mood.dayWeight))
      hemi.groundColor.copy(hasEnv ? mood.hemiGround : mixHex('#182234', '#c6cfdc', mood.dayWeight))
      hemi.intensity = hasEnv ? mood.hemiIntensity : mood.hemiIntensityNoSky
      renderer.toneMappingExposure = T.MathUtils.lerp(1, 0.96, night)
    }
    applyHeroNightGlow(models, indoor ? night * 0.55 : night)
    renderer.autoClear = !useComposer
    renderer.toneMapping = hasEnv && !useComposer ? T.ACESFilmicToneMapping : T.NoToneMapping
    if (effects?.setMood) effects.setMood(indoor, night)
    else effects?.setIndoor?.(indoor)
    hooks.onPhase?.(mood.phase)
  }

  function applyCampusQuality(next, sky) {
    if (!campus || !next.environment) return
    const preset = presets[next.quality]
    const level = Math.min(preset.aniso, renderer.capabilities.getMaxAnisotropy())
    setLighting(sky ? next.quality : 'fast', next.building === 'all', mood.landscape)
    applyAnisotropy(campus, level, (obj) => {
      if (obj.isInstancedMesh) obj.castShadow = next.quality !== 'fast' && obj.receiveShadow
    })
  }

  function setQuality(next, kit, sky, post) {
    const { quality } = next
    const ultraReady = quality === 'ultra' && Boolean(sky && post)
    const preset = presets[quality]
    const shadowSize = Math.min(renderer.capabilities.maxTextureSize, preset.shadow)
    if (sun.shadow.mapSize.x !== shadowSize) {
      sun.shadow.map?.dispose()
      sun.shadow.map = null
      sun.shadow.mapSize.set(shadowSize, shadowSize)
    }
    if (!ultraReady && effects) {
      effects.dispose()
      effects = null
    }
    const level = Math.min(preset.aniso, renderer.capabilities.getMaxAnisotropy())
    applyAnisotropy(models, level, (obj) => {
      kit?.apply(obj, ultraReady)
    })
    applyCampusQuality(next, sky)
    resizeBuffers(viewport.clientWidth, viewport.clientHeight)
    if (ultraReady && !effects) {
      try {
        effects = post.createEffects(renderer, scene, camera, render)
      } catch (error) {
        renderer.autoClear = true
        throw qualityError('ultra', error)
      }
    }
    applyLighting(next, sky, ultraReady)
  }

  function applySunAndShadows(next, sky) {
    if (!bounds || bounds.isEmpty()) return
    const indoor = Boolean(next.floor)
    const center = bounds.getCenter(new T.Vector3())
    const span =
      bounds.getSize(new T.Vector3()).length() * (indoor ? 0.58 : 0.55) +
      (next.environment && !indoor ? 55 : indoor ? 8 : 0)
    shadow.position.set(center.x, bounds.min.y - 0.05, center.z)
    sun.target.position.copy(center)
    const dir = indoor ? INDOOR_SUN : sky || mood.dayWeight < 0.92 ? mood.lightDir : FALLBACK_SUN
    sun.position.copy(center).addScaledVector(dir, span + 260)
    Object.assign(sun.shadow.camera, {
      left: -span,
      right: span,
      top: span,
      bottom: -span,
      far: span * 3 + 600,
    })
    sun.shadow.camera.updateProjectionMatrix()
    renderer.shadowMap.needsUpdate = true
  }

  function applyBuildingVisibility(root, id, next) {
    const focus = id === next.building
    const level = focus ? next.floor : 0
    const split = focus && !level ? next.explode : 0
    root.traverse((obj) => {
      const floor = /^floor:?([ABC])-F(\d+)/i.exec(obj.name)
      if (floor) {
        obj.visible = !level || level === Number(floor[2])
        obj.position.y = (Number(floor[2]) - 1) * split
      }
      if (/^(tower|ceiling)/i.test(obj.name)) obj.visible = !level && !split
    })
    const overview = next.building === 'all'
    if (!focus && !overview) return null
    root.updateMatrixWorld(true)
    const box = new T.Box3()
    root.traverseVisible((obj) => {
      if (obj.isMesh) box.union(obj.geometry.boundingBox.clone().applyMatrix4(obj.matrixWorld))
    })
    if (overview) {
      const tag = tagById.get(id)
      if (tag && !box.isEmpty()) {
        box.getCenter(tag.position)
        tag.position.y = box.max.y + 8
        tag.position.z -= 5
        tag.ready = true
      }
    }
    return box
  }

  function reset() {
    if (!bounds || canvas.hidden) return
    const w = viewport.clientWidth,
      h = viewport.clientHeight
    if (!w || !h) return
    resizeBuffers(w, h)
    for (const tag of tags) tag.half = 0
    const center = bounds.getCenter(new T.Vector3())
    const single = !!state.floor
    const overview = state.building === 'all'
    const full = overview && state.environment && !state.route
    const portrait = w < 760 && matchMedia('(orientation: portrait)').matches
    const tall = portrait && h > w * 1.55
    const eye = single
      ? [0.16, 1, 0.43]
      : full
        ? tall
          ? [1, 1.8, 0.12]
          : [0.07, 1.45, 1]
        : overview
          ? [0.14, 1.18, 1]
          : [0.36, 0.81, 1]
    const direction = new T.Vector3(...eye).normalize()
    camera.position.copy(center).add(direction)
    controls.target.copy(center)
    camera.lookAt(center)
    camera.updateMatrixWorld()
    camera.fov = single ? 22 : full ? 32 : 40
    camera.aspect = w / h
    const focal = h / 2 / Math.tan((camera.fov * Math.PI) / 360)
    const fitWidth = Math.max(110, w - (overview ? 28 : 88))
    const fitHeight = Math.max(90, h - (portrait ? 208 : 146))
    let distance = 10
    for (const x of [bounds.min.x, bounds.max.x])
      for (const y of [bounds.min.y, bounds.max.y])
        for (const z of [bounds.min.z, bounds.max.z]) {
          const p = new T.Vector3(x, y, z).applyMatrix4(camera.matrixWorldInverse)
          distance = Math.max(
            distance,
            p.z + 1 + 2 * focal * Math.max(Math.abs(p.x) / fitWidth, Math.abs(p.y) / fitHeight),
          )
        }
    camera.position.copy(center).addScaledVector(direction, distance * (full ? 0.96 : 1.015))
    controls.maxDistance = Math.max(2600, distance * 1.45)
    camera.setViewOffset(w, h, overview ? 0 : 14, portrait ? 13 : 0, w, h)
    camera.updateProjectionMatrix()
    controls.update()
    render()
  }
  new ResizeObserver(reset).observe(viewport)

  function overlay(s) {
    for (const obj of paths.children) {
      obj.geometry.dispose()
      obj.material.dispose()
    }
    paths.clear()
    const visible = (n) =>
      n &&
      (s.building === 'all' || (s.building === n.f[0] && (!s.floor || n.f === s.building + '-F' + s.floor)))
    const point = (n) =>
      new T.Vector3(n.p[0], n.p[2] + 0.65 + (s.floor ? 0 : s.explode * (Number(n.f.slice(3)) - 1)), -n.p[1])
    const props = { depthTest: false, depthWrite: false, transparent: true }
    const multi = s.building === 'all'
    const radius = multi ? 1.3 : 0.43
    const tube = new T.MeshBasicMaterial({ ...props, color: 0x166bea })
    for (const { a, b, e } of s.route?.hops || []) {
      if (!visible(a) || !visible(b)) continue
      const p = point(a),
        q = point(b)
      if (p.distanceTo(q) < 0.01) continue
      if (e.kind === 'estimate') {
        const line = new T.Line(
          new T.BufferGeometry().setFromPoints([p, q]),
          new T.LineDashedMaterial({ ...props, color: 0xc36619, dashSize: 6, gapSize: 4 }),
        )
        line.computeLineDistances()
        paths.add(line)
      } else {
        const geometry = new T.TubeGeometry(new T.LineCurve3(p, q), 1, radius, 8, false)
        paths.add(new T.Mesh(geometry, tube))
      }
    }
    for (const n of [s.from, s.to]) {
      if (!visible(n)) continue
      for (const border of [true, false]) {
        const color = border ? 0xffffff : n === s.from ? 0x109571 : 0xe33d58
        const marker = new T.Mesh(
          new T.SphereGeometry(radius * (border ? 4.3 : 3.2), 20, 12),
          new T.MeshBasicMaterial({ ...props, color }),
        )
        marker.position.copy(point(n))
        marker.renderOrder = border ? 2 : 3
        paths.add(marker)
      }
    }
  }

  function hydrate(next, current, kit, missingRest) {
    requestAnimationFrame(() => {
      if (generation !== current || canvas.hidden) return
      const needSky = next.quality !== 'fast' && !skyDone
      const needPost = next.quality === 'ultra' && !postModule
      if (needSky || needPost) {
        Promise.all([
          next.quality === 'fast' ? null : skyDone ? skyValue : daylight(),
          next.quality === 'ultra' ? postModule || cinematic() : null,
        ])
          .then(([sky, post]) => {
            if (canvas.hidden || !state || state.quality !== next.quality) return
            if (state.quality === 'ultra' && !sky) {
              downgrade(qualityError('ultra', new Error('HDR sky unavailable')), 'ultra')
              return
            }
            try {
              setQuality(state, kit, sky, post)
            } catch (error) {
              if (error.quality) downgrade(error, error.quality)
              return
            }
            applySunAndShadows(state, sky)
            render()
            if (kit && !sky && !skyWarned) {
              skyWarned = true
              hooks.onNotice?.('天空光照不可用，已保留原始贴图和材质')
            }
          })
          .catch((error) => {
            if (state?.quality === 'ultra' && !canvas.hidden) downgrade(error, 'ultra')
          })
      }
      if (next.environment && !campus) {
        surroundings()
          .then(() => {
            if (canvas.hidden || !state || !state.environment) return
            campus.visible = true
            shadow.visible = false
            applyCampusQuality(state, state.quality === 'fast' ? null : skyValue)
            renderer.shadowMap.needsUpdate = true
            render()
          })
          .catch((err) => {
            if (state?.environment && !canvas.hidden) hooks.onEnvError?.(err)
          })
      }
      if ((next.environment || next.building === 'all') && missingRest.length) {
        const suffix = kit ? '.glb' : '-lite.glb'
        for (const id of missingRest) {
          model(id, kit)
            .then((root) => {
              if (
                canvas.hidden ||
                !state ||
                state.quality !== next.quality ||
                (!state.environment && state.building !== 'all')
              )
                return
              if (!readyRoots.has(id + suffix)) return
              const ultraReady = state.quality === 'ultra' && Boolean(skyValue && postModule)
              const level = Math.min(presets[state.quality].aniso, renderer.capabilities.getMaxAnisotropy())
              applyAnisotropy(root, level, (obj) => {
                kit?.apply(obj, ultraReady)
              })
              applyHeroNightGlow(root, state.floor ? mood.nightGlow * 0.55 : mood.nightGlow)
              applyBuildingVisibility(root, id, state)
              if (!models.children.includes(root)) models.add(root)
              renderer.shadowMap.needsUpdate = true
              render()
            })
            .catch((err) => {
              console.warn('Background building unavailable', id, err)
            })
        }
      }
    })
  }

  async function show(next) {
    const current = ++generation
    if (next.quality === 'ultra' && !floatColor)
      throw qualityError('ultra', new Error('Floating-point color buffers unavailable'))
    const overview = next.building === 'all'
    const allBuildings = Object.keys(data.buildings)
    const wanted = overview || next.environment ? allBuildings : [next.building]
    const primary = !overview
      ? [next.building]
      : next.route
        ? [...new Set([next.from.f[0], next.to.f[0]])]
        : allBuildings
    const rest = wanted.filter((b) => !primary.includes(b))
    const { kit, loaded } = await loadModels(primary, next.quality)
    if (generation !== current) return
    const sky = next.quality === 'fast' ? null : skyDone ? skyValue : null
    const post = next.quality === 'ultra' ? postModule : null
    if (next.quality === 'ultra' && skyDone && !sky)
      throw qualityError('ultra', new Error('HDR sky unavailable'))
    const prevIndoor = Boolean(state?.floor)
    const nextIndoor = Boolean(next.floor)
    const prevTime = state?.time
    const prevMoodKey = mood.key
    mood = computeSolarMood(next.time)
    const fit =
      !state ||
      state.building !== next.building ||
      state.floor !== next.floor ||
      state.explode !== next.explode ||
      state.environment !== next.environment ||
      (overview && !!state.route !== !!next.route) ||
      canvas.hidden
    const refresh =
      !state ||
      state.quality !== next.quality ||
      state.environment !== next.environment ||
      state.building !== next.building ||
      prevIndoor !== nextIndoor ||
      prevTime !== next.time ||
      prevMoodKey !== mood.key ||
      canvas.hidden
    if (next.quality === 'fast' && state && state.quality !== 'fast') {
      // Release the full-resolution GPU allocations. Keep decoded data for a network-free switch back.
      const resources = new Set()
      for (const root of detailedRoots) {
        root.traverse((obj) => {
          if (!obj.isMesh) return
          kitValue?.apply(obj, false)
          resources.add(obj.geometry)
          resources.add(obj.material)
          for (const value of Object.values(obj.material)) if (value?.isTexture) resources.add(value)
        })
      }
      resources.forEach((r) => r.dispose())
    }
    state = next
    canvas.hidden = false
    if (campus) campus.visible = next.environment
    scene.fog = next.environment ? haze : null
    controls.maxPolarAngle = next.environment ? Math.PI * 0.466 : Math.PI * 0.49
    shadow.visible = !next.environment || !campus
    const suffix = kit ? '.glb' : '-lite.glb'
    const mounted = primary.map((id, index) => [id, loaded[index]])
    const missingRest = []
    for (const id of rest) {
      const cached = readyRoots.get(id + suffix)
      if (cached) mounted.push([id, cached])
      else missingRest.push(id)
    }
    models.clear()
    for (const [, root] of mounted) models.add(root)
    if (refresh) setQuality(next, kit, sky, post)
    bounds = new T.Box3()
    for (const tag of tags) tag.ready = false
    for (const [id, root] of mounted) {
      const box = applyBuildingVisibility(root, id, next)
      if (!box || box.isEmpty()) continue
      if (!overview || !next.route || [next.from.f[0], next.to.f[0]].includes(id)) bounds.union(box)
    }
    if (bounds.isEmpty()) throw new Error('Missing floor geometry')
    if (overview && next.environment && !next.route && data.outdoor)
      for (const [x, y] of data.outdoor.boundary) bounds.expandByPoint(new T.Vector3(x, 0, -y))
    applySunAndShadows(next, sky)
    overlay(next)
    syncRoomTags(next)
    if (fit) reset()
    render()
    hydrate(next, current, kit, missingRest)
    if (kit && skyDone && !sky && !skyWarned) {
      skyWarned = true
      return '天空光照不可用，已保留原始贴图和材质'
    }
  }
  return {
    show,
    reset,
    hide() {
      generation++
      canvas.hidden = true
      roomLayer.hidden = true
      tags.forEach((t) => (t.label.hidden = true))
    },
    refreshTime() {
      if (!state || canvas.hidden || state.time !== 'auto') return
      const nextMood = computeSolarMood('auto')
      if (nextMood.phase === mood.phase && Math.abs(nextMood.elDeg - mood.elDeg) < 0.25) return
      mood = nextMood
      const sky = state.quality === 'fast' ? null : skyDone ? skyValue : null
      const ultraReady = state.quality === 'ultra' && Boolean(sky && effects)
      applyLighting(state, sky, ultraReady)
      applyCampusQuality(state, sky)
      applySunAndShadows(state, sky)
      render()
    },
    zoom(factor) {
      const offset = camera.position.clone().sub(controls.target)
      const length = T.MathUtils.clamp(offset.length() / factor, controls.minDistance, controls.maxDistance)
      camera.position.copy(controls.target).add(offset.setLength(length))
      controls.update()
      render()
    },
  }
}
