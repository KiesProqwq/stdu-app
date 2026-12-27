// All geometry in this group uses campus metres, Z up. Rotate once at the root.
import * as T from 'three'
import { mergeGeometries } from 'three/examples/jsm/utils/BufferGeometryUtils.js'
import * as map from 'twin-scene/campusMap'
import * as tex from 'twin-scene/campusTextures'
import { macroTexture, paverTexture, withMacroTint } from 'twin-scene/siteTextures'
import { pointInPolygon, hashString, ribbonGeometry } from 'twin-scene/siteGeometry'
import { hedgeLines, hedgeGeometry, shrubs, SHRUB_COLOURS } from 'twin-scene/campusPlanting'
import { courtFurniture, parkedCars, CAR_COLOURS } from 'twin-scene/campusProps'
import { cityBackdrop, fenceGeometry } from 'twin-scene/campusBackdrop'

const yieldFrame = () => new Promise((resolve) => setTimeout(resolve, 0))

async function texture(name, color = true) {
  const image = await new T.TextureLoader().loadAsync(new URL(name, import.meta.url).href)
  image.wrapS = image.wrapT = T.RepeatWrapping
  if (color) image.colorSpace = T.SRGBColorSpace
  image.anisotropy = 4
  return image
}

const solid = (color, opts = {}) => new T.MeshLambertMaterial({ color, ...opts })
const flat = (map, color = 0xffffff, opts = {}) => solid(color, { map, depthWrite: false, ...opts })
const facing = { side: T.DoubleSide }

function signedArea(ring) {
  let sum = 0
  for (let i = 0; i < ring.length; i++) {
    const [x1, y1] = ring[i]
    const [x2, y2] = ring[(i + 1) % ring.length]
    sum += x1 * y2 - x2 * y1
  }
  return sum / 2
}

// Soft outward fade around the campus boundary to avoid a hard turf cutout on the overview map.
function boundarySkirtGeometry(boundary, innerOffset, outerOffset, z) {
  let pts = boundary.map(([x, y]) => [x, y])
  if (pts.length > 3) {
    const [x0, y0] = pts[0]
    const [xn, yn] = pts[pts.length - 1]
    if (Math.hypot(x0 - xn, y0 - yn) < 1e-4) pts.pop()
  }
  if (signedArea(pts) < 0) pts.reverse()
  const n = pts.length
  const normals = []
  for (let i = 0; i < n; i++) {
    const a = pts[(i - 1 + n) % n]
    const b = pts[i]
    const c = pts[(i + 1) % n]
    const l1 = Math.hypot(b[0] - a[0], b[1] - a[1]) || 1
    const l2 = Math.hypot(c[0] - b[0], c[1] - b[1]) || 1
    const n1 = [(b[1] - a[1]) / l1, -(b[0] - a[0]) / l1]
    const n2 = [(c[1] - b[1]) / l2, -(c[0] - b[0]) / l2]
    let mx = n1[0] + n2[0]
    let my = n1[1] + n2[1]
    const ml = Math.hypot(mx, my)
    if (ml < 1e-4) {
      normals.push(n1)
    } else {
      mx /= ml
      my /= ml
      const dot = Math.max(0.45, mx * n1[0] + my * n1[1])
      const scale = Math.min(2.1, 1 / dot)
      normals.push([mx * scale, my * scale])
    }
  }
  const positions = []
  const uvs = []
  const normArr = []
  for (let i = 0; i < n; i++) {
    const j = (i + 1) % n
    const [ax, ay] = pts[i]
    const [bx, by] = pts[j]
    const [nax, nay] = normals[i]
    const [nbx, nby] = normals[j]
    const aIn = [ax + nax * innerOffset, ay + nay * innerOffset]
    const aOut = [ax + nax * outerOffset, ay + nay * outerOffset]
    const bIn = [bx + nbx * innerOffset, by + nby * innerOffset]
    const bOut = [bx + nbx * outerOffset, by + nby * outerOffset]
    const verts = [
      [aIn, 0],
      [aOut, 1],
      [bOut, 1],
      [aIn, 0],
      [bOut, 1],
      [bIn, 0],
    ]
    for (const [[vx, vy], u] of verts) {
      positions.push(vx, vy, z)
      normArr.push(0, 0, 1)
      uvs.push(u, 0.5)
    }
  }
  const geom = new T.BufferGeometry()
  geom.setAttribute('position', new T.Float32BufferAttribute(positions, 3))
  geom.setAttribute('normal', new T.Float32BufferAttribute(normArr, 3))
  geom.setAttribute('uv', new T.Float32BufferAttribute(uvs, 2))
  return geom
}

function skirtTexture(peakAlpha, reverse = false) {
  const cv = document.createElement('canvas')
  cv.width = 64
  cv.height = 4
  const ctx = cv.getContext('2d')
  const grad = ctx.createLinearGradient(0, 0, cv.width, 0)
  const stops = reverse
    ? [
        [0, 0],
        [0.45, peakAlpha * 0.28],
        [0.82, peakAlpha * 0.72],
        [1, peakAlpha],
      ]
    : [
        [0, peakAlpha],
        [0.2, peakAlpha * 0.65],
        [0.55, peakAlpha * 0.22],
        [1, 0],
      ]
  for (const [pos, alpha] of stops) grad.addColorStop(pos, `rgba(255,255,255,${alpha.toFixed(3)})`)
  ctx.fillStyle = grad
  ctx.fillRect(0, 0, cv.width, cv.height)
  const t = new T.CanvasTexture(cv)
  t.wrapS = T.ClampToEdgeWrapping
  t.wrapT = T.ClampToEdgeWrapping
  return t
}

// Normalize anomalous uncategorized high-rise tags on wide low-rise campus halls (e.g. X38 beside the stadium).
function normalizeContextBlocks(blocks) {
  return blocks.map((b) => {
    const area = Math.abs(signedArea(b.footprint))
    if (b.category === 'other' && b.height_m > 36 && area > 4000) {
      return { ...b, category: 'sports', height_m: 15.5, levels: 3, _hallCrown: true }
    }
    return b
  })
}

// Add rhythmic skylights and roof structural ribs on large normalized sports/lab halls so they read cleanly from above.
function hallRoofCrown(blocks) {
  const frames = []
  const glass = []
  const pushBox = (list, sx, sy, sz, x, y, z, angle) => {
    const g = new T.BoxGeometry(sx, sy, sz).toNonIndexed()
    g.rotateZ(angle)
    g.translate(x, y, z)
    g.deleteAttribute('uv')
    list.push(g)
  }
  for (const b of blocks) {
    if (!b._hallCrown || b.footprint.length < 4) continue
    const pts = b.footprint
    let bestLen = 0,
      angle = 0
    for (let i = 0; i < pts.length; i++) {
      const [x1, y1] = pts[i]
      const [x2, y2] = pts[(i + 1) % pts.length]
      const len = Math.hypot(x2 - x1, y2 - y1)
      if (len > bestLen) {
        bestLen = len
        angle = Math.atan2(y2 - y1, x2 - x1)
      }
    }
    const c = Math.cos(angle),
      s = Math.sin(angle)
    let uMin = Infinity,
      uMax = -Infinity,
      vMin = Infinity,
      vMax = -Infinity
    for (const [x, y] of pts) {
      const u = x * c + y * s
      const v = -x * s + y * c
      if (u < uMin) uMin = u
      if (u > uMax) uMax = u
      if (v < vMin) vMin = v
      if (v > vMax) vMax = v
    }
    const uMid = (uMin + uMax) / 2
    const vMid = (vMin + vMax) / 2
    const spanU = uMax - uMin - 12
    const spanV = vMax - vMin - 10
    if (spanU < 24 || spanV < 14) continue
    const toWorld = (u, v) => [u * c - v * s, u * s + v * c]
    const roofZ = b.height_m
    // Central raised clerestory spine and glazed skylight bays.
    const bays = Math.max(3, Math.min(6, Math.round(spanU / 24)))
    const bayStep = spanU / bays
    for (let i = 0; i < bays; i++) {
      const u = uMin + 6 + bayStep * (i + 0.5)
      const [wx, wy] = toWorld(u, vMid)
      const bayLen = bayStep * 0.66
      const bayWid = spanV * 0.62
      pushBox(frames, bayLen + 1.2, bayWid + 1.2, 0.72, wx, wy, roofZ + 0.36, angle)
      pushBox(glass, bayLen - 0.6, bayWid - 0.8, 0.24, wx, wy, roofZ + 0.76, angle)
    }
    // Transverse structural ribs across the roof span.
    const ribs = bays + 1
    for (let i = 0; i <= ribs; i++) {
      const u = uMin + 6 + (spanU * i) / ribs
      const [wx, wy] = toWorld(u, vMid)
      pushBox(frames, 0.9, spanV + 2.4, 0.48, wx, wy, roofZ + 0.24, angle)
    }
  }
  return {
    frames: frames.length ? mergeGeometries(frames) : null,
    glass: glass.length ? mergeGeometries(glass) : null,
  }
}

// Build a pixel-masked lit-window emissive texture directly from facadeCanvas's surface map (B > 100 = glass).
function windowGlowTexture(surface, seed) {
  const src = surface?.image
  if (!src) return null
  const w = src.width,
    h = src.height
  const sctx = src.getContext('2d')
  if (!sctx) return null
  const data = sctx.getImageData(0, 0, w, h).data
  const cv = document.createElement('canvas')
  cv.width = w
  cv.height = h
  const ctx = cv.getContext('2d')
  const out = ctx.createImageData(w, h)
  const dst = out.data
  const cell = Math.max(12, Math.round(Math.min(w, h) / 24))
  const cols = Math.ceil(w / cell)
  const tones = [
    [255, 214, 138],
    [255, 232, 182],
    [248, 188, 102],
    [214, 230, 255],
  ]
  for (let y = 0; y < h; y++) {
    const gy = (y / cell) | 0
    for (let x = 0; x < w; x++) {
      const i = (y * w + x) * 4
      if (data[i + 2] < 100) {
        dst[i + 3] = 255
        continue
      }
      const gx = (x / cell) | 0
      const hash = ((gx * 73856093) ^ (gy * 19349663) ^ (seed * 83492791)) >>> 0
      if (hash % 100 < 56) {
        const tone = tones[hash % 17 === 0 ? 3 : hash % 3]
        const dim = 0.72 + ((hash >> 8) % 28) / 100
        dst[i] = Math.min(255, (tone[0] * dim) | 0)
        dst[i + 1] = Math.min(255, (tone[1] * dim) | 0)
        dst[i + 2] = Math.min(255, (tone[2] * dim) | 0)
      }
      dst[i + 3] = 255
    }
  }
  ctx.putImageData(out, 0, 0)
  const texOut = new T.CanvasTexture(cv)
  texOut.colorSpace = T.SRGBColorSpace
  texOut.wrapS = texOut.wrapT = T.RepeatWrapping
  texOut.anisotropy = 4
  return texOut
}

function lampPoolTexture() {
  const cv = document.createElement('canvas')
  cv.width = 64
  cv.height = 64
  const ctx = cv.getContext('2d')
  const g = ctx.createRadialGradient(32, 32, 2, 32, 32, 31)
  g.addColorStop(0, 'rgba(255,220,142,0.88)')
  g.addColorStop(0.35, 'rgba(255,198,110,0.42)')
  g.addColorStop(0.7, 'rgba(245,172,82,0.12)')
  g.addColorStop(1, 'rgba(245,172,82,0)')
  ctx.fillStyle = g
  ctx.fillRect(0, 0, 64, 64)
  const texOut = new T.CanvasTexture(cv)
  texOut.colorSpace = T.SRGBColorSpace
  return texOut
}

// Keep the fast materials and the PBR variations on the same campus geometry.
function lightingVariants(root, cityMaterials, surfaces, nightCtx) {
  const meshes = []
  const variants = new Map()
  const windowLitMats = new Set(nightCtx.windowMats)
  root.traverse((mesh) => {
    if (!mesh.isMesh) return
    const mat = mesh.material
    if (mat.isMeshLambertMaterial && !variants.has(mat)) {
      const surface = surfaces.get(mat)
      const lit = new T.MeshStandardMaterial({
        color: mat.color.clone(),
        map: mat.map,
        emissive: mat.emissive ? mat.emissive.clone() : new T.Color(0x000000),
        emissiveMap: mat.emissiveMap || null,
        emissiveIntensity: mat.emissiveIntensity ?? 1,
        vertexColors: mat.vertexColors,
        side: mat.side,
        depthWrite: mat.depthWrite,
        transparent: mat.transparent,
        opacity: mat.opacity,
        alphaTest: mat.alphaTest,
        roughness: surface ? 1 : 0.92,
        metalness: surface ? 1 : 0,
        roughnessMap: surface || null,
        metalnessMap: surface || null,
      })
      lit.onBeforeCompile = mat.onBeforeCompile
      lit.customProgramCacheKey = mat.customProgramCacheKey
      variants.set(mat, lit)
      if (nightCtx.windowMats.has(mat)) windowLitMats.add(lit)
    }
    meshes.push({ mesh, mat })
  })
  const setMatColor = (mat, hex) => {
    if (!mat || !hex) return
    mat.color.set(hex)
    const lit = variants.get(mat)
    if (lit) lit.color.set(hex)
  }
  return (quality, overview, mood) => {
    const night = mood?.nightGlow ?? 0
    if (mood) {
      setMatColor(nightCtx.surround, mood.surround)
      setMatColor(nightCtx.avenue, mood.avenue)
      setMatColor(nightCtx.innerFadeMat, mood.surround)
      setMatColor(nightCtx.outerFadeMat, mood.outerFade)
      if (nightCtx.outerFadeMat) {
        const op = 1 - night * 0.55
        nightCtx.outerFadeMat.opacity = op
        const litOut = variants.get(nightCtx.outerFadeMat)
        if (litOut) litOut.opacity = op
      }
      for (const m of nightCtx.skylineMats) m.color.set(mood.skyline)
      if (nightCtx.skylineRoof) nightCtx.skylineRoof.color.set(mood.skylineRoof)
      const glow = night * 1.15
      for (const m of windowLitMats) m.emissiveIntensity = glow
      if (nightCtx.lampBulbs) {
        nightCtx.lampBulbs.visible = night > 0.04
        const gain = 0.9 + night * 1.35
        nightCtx.lampBulbs.material.color.setRGB(1.0 * gain, 0.8 * gain, 0.45 * gain)
      }
      if (nightCtx.lampPools) {
        nightCtx.lampPools.visible = night > 0.04
        nightCtx.lampPools.material.opacity = night * 0.48
      }
    }
    for (const { mesh, mat } of meshes) {
      if (mesh.userData.overviewOnly) mesh.visible = overview
      const city = quality === 'ultra' && !overview && cityMaterials.get(mat)
      mesh.material = city || (quality !== 'fast' && variants.get(mat)) || mat
      if (mesh.userData.liteCount != null)
        mesh.count = quality === 'fast' ? mesh.userData.liteCount : mesh.instanceMatrix.count
    }
  }
}

function layer(root, geometry, material, order = 0, cast = true) {
  if (!geometry) return
  const mesh = new T.Mesh(geometry, material)
  mesh.receiveShadow = true
  mesh.castShadow = order === 0 && cast
  mesh.renderOrder = order
  root.add(mesh)
}

function instances(root, list, geometry, material, place, shadows = true) {
  if (!list.length) return
  const mesh = new T.InstancedMesh(geometry, material, list.length)
  const obj = new T.Object3D()
  if (list[0].rank != null) {
    list = [...list].sort((a, b) => a.rank - b.rank)
    mesh.userData.liteCount = list.filter((item) => item.rank < 0.48).length
  }
  list.forEach((item, i) => {
    const color = place(item, obj)
    obj.updateMatrix()
    mesh.setMatrixAt(i, obj.matrix)
    if (color) mesh.setColorAt(i, new T.Color(color))
  })
  mesh.receiveShadow = mesh.castShadow = shadows
  root.add(mesh)
}

// Crossed leaf clusters with radial normals keep their volume from ground level up to the aerial view.
function crown(conifer) {
  const cards = []
  const clusters = conifer
    ? [
        [0, 0, -0.54, 1, 0.48],
        [0, 0, 0, 0.78, 0.55],
        [0, 0, 0.5, 0.52, 0.53],
      ]
    : [
        [0, 0, 0.08, 0.98, 0.95],
        [0.4, 0.1, -0.24, 0.68, 0.66],
        [-0.38, -0.12, -0.26, 0.67, 0.64],
        [0, 0, 0.52, 0.54, 0.56],
      ]
  clusters.forEach(([x, y, z, w, h], i) => {
    for (let j = 0; j < 3; j++) {
      const card = new T.PlaneGeometry(w * 2, h * 2)
      card
        .rotateX(j === 2 ? 0.35 : 1.42)
        .rotateZ((j * Math.PI) / 2 + i * 0.76)
        .translate(x, y, z)
      const normal = card.attributes.normal
      for (let k = 0; k < normal.count; k++) {
        const v = new T.Vector3().fromBufferAttribute(card.attributes.position, k).normalize()
        normal.setXYZ(k, v.x, v.y, v.z)
      }
      cards.push(card)
    }
  })
  return mergeGeometries(cards)
}

async function vegetation(root, outdoor, blocks, rings, leaves) {
  const { boundary, ways, areas } = outdoor
  const keepOut = { rings, ways, clear: [] }
  const lamps = map.roadLamps(ways, rings)
  const street = map.streetTrees(
    ways,
    areas,
    keepOut,
    4000,
    lamps.map((l) => [l.x, l.y]),
  )
  const trees = [
    ...street,
    ...map.mapTrees(areas, keepOut),
    ...map.infillTrees(boundary, ways, rings, areas),
  ].filter((t) => pointInPolygon([t.x, t.y], boundary))
  await yieldFrame()
  const hedge = hedgeLines(ways, areas, rings, [])
  const bushes = shrubs(ways, areas, blocks, rings, hedge, trees)
  const foliage = tex.foliageTexture(93, 2)
  layer(root, hedgeGeometry(hedge, 0), solid(0xffffff, { map: foliage, vertexColors: true }))
  instances(root, bushes, new T.IcosahedronGeometry(1, 0), solid(0xffffff), (b, o) => {
    o.position.set(b.x, b.y, b.h * 0.43)
    o.scale.set(b.r, b.r, b.h * 0.61)
    return SHRUB_COLOURS[b.colour]
  })
  layer(root, map.treePits(street, 0.008), flat(tex.treeGrateTexture(2)), -6)
  await yieldFrame()
  const pole = new T.CylinderGeometry(0.6, 1, 1, 6).rotateX(Math.PI / 2)
  instances(root, trees, pole, solid(0xffffff), (t, o) => {
    o.position.set(t.x, t.y, t.height * 0.28)
    o.scale.set(0.19, 0.19, t.height * 0.57)
    return map.MAP_SPECIES[t.species].trunk
  })
  const canopy = solid(0xffffff, { ...facing, map: leaves, alphaTest: 0.45 })
  // Both faces of a leaf share the same outward crown normal.
  canopy.onBeforeCompile = (shader) => {
    shader.fragmentShader = shader.fragmentShader.replace(
      '#include <normal_fragment_begin>',
      T.ShaderChunk.normal_fragment_begin.replace('normal *= faceDirection;', ''),
    )
  }
  for (const conifer of [false, true]) {
    instances(
      root,
      trees.filter((t) => (t.species === 3) === conifer),
      crown(conifer),
      canopy,
      (t, o) => {
        const sp = map.MAP_SPECIES[t.species]
        const r = (t.height * sp.crown_ratio) / 2
        o.position.set(t.x, t.y, t.height - r)
        o.rotation.z = t.rotation
        o.scale.set(t.crownRadius * 1.12, t.crownRadius * 1.12, r * 1.04)
        return new T.Color(0xffffff)
          .lerp(new T.Color(sp.crown_colours[t.colour]), conifer ? 0.75 : 0.4)
          .multiplyScalar(0.86 + 0.28 * t.rank)
      },
    )
  }
  const metal = solid('#566162')
  instances(root, lamps, pole, metal, (l, o) => {
    o.position.set(l.x, l.y, 2.62)
    o.scale.set(0.1, 0.1, 5.24)
  })
  instances(root, lamps, new T.BoxGeometry(1.45, 0.4, 0.16), metal, (l, o) => {
    o.position.set(l.x + 0.56 * Math.cos(l.rotation), l.y + 0.56 * Math.sin(l.rotation), 5.2)
    o.rotation.z = l.rotation
  })
  let lampBulbs = null,
    lampPools = null
  if (lamps.length) {
    lampBulbs = new T.InstancedMesh(
      new T.SphereGeometry(0.28, 8, 6),
      new T.MeshBasicMaterial({ color: '#ffcf72', fog: true }),
      lamps.length,
    )
    lampPools = new T.InstancedMesh(
      new T.PlaneGeometry(11.5, 11.5),
      new T.MeshBasicMaterial({
        map: lampPoolTexture(),
        transparent: true,
        opacity: 0,
        depthWrite: false,
        blending: T.AdditiveBlending,
      }),
      lamps.length,
    )
    const obj = new T.Object3D()
    lamps.forEach((l, i) => {
      const lx = l.x + 0.92 * Math.cos(l.rotation)
      const ly = l.y + 0.92 * Math.sin(l.rotation)
      obj.position.set(lx, ly, 5.06)
      obj.rotation.set(0, 0, 0)
      obj.scale.set(1, 1, 1)
      obj.updateMatrix()
      lampBulbs.setMatrixAt(i, obj.matrix)
      obj.position.set(lx, ly, 0.04)
      obj.updateMatrix()
      lampPools.setMatrixAt(i, obj.matrix)
    })
    lampBulbs.visible = false
    lampPools.visible = false
    lampPools.renderOrder = -1
    root.add(lampBulbs, lampPools)
  }
  const cars = parkedCars(areas)
  for (const body of [true, false])
    instances(
      root,
      cars,
      body ? new T.BoxGeometry(4.35, 1.86, 0.85) : new T.BoxGeometry(2.63, 1.64, 0.62),
      solid(body ? 0xffffff : 0x425562),
      (c, o) => {
        o.position.set(c.x, c.y, body ? 0.62 : 1.31)
        o.rotation.z = c.rotation
        if (body) return CAR_COLOURS[c.colour]
      },
    )
  root.userData.trees = trees.length
  return { lampBulbs, lampPools }
}

export async function landscape(outdoor, buildings) {
  const [grass, asphalt, leaves] = await Promise.all([
    texture('grass_detail.jpg'),
    texture('asphalt_diff.jpg'),
    texture('leaf_cluster.png'),
  ])
  const root = new T.Group()
  const cityMaterials = new Map(),
    surfaces = new Map()
  root.name = 'campus'
  root.rotation.x = -Math.PI / 2
  root.position.y = -0.14
  const { boundary, ways, areas } = outdoor
  const blocks = normalizeContextBlocks(outdoor.context_buildings)
  const detailed = Object.values(buildings).map((b) => b.ring)
  const rings = [...detailed, ...blocks.map((b) => b.footprint)]
  const macro = macroTexture(61)
  const lawn = (color, tile) => {
    const c = new T.Color(color)
    const grey = (c.r + c.g + c.b) / 3
    c.lerp(new T.Color(grey, grey, grey), 0.18).multiplyScalar(1.15)
    return withMacroTint(flat(grass, c), macro, tile, 0.78)
  }
  const pavement = flat(paverTexture('#c5bfb6', '#868482', 12, 12, 97, 2))
  const granite = flat(paverTexture('#b9bcbd', '#808484', 8, 8, 99, 2))
  const brick = flat(paverTexture('#b87862', '#724f43', 24, 12, 98, 2))
  const road = flat(asphalt, '#96989d')
  // Keep the city schematic and subdued, outside the campus boundary.
  const hull = map.convexHull(boundary)
  const outer = cityBackdrop(hull, [-45, 60], 1130)
  const skyward = new T.Group()
  skyward.name = 'illustrative-city'
  root.add(skyward)
  const surround = flat(null, '#d1dbd5'),
    avenue = flat(null, '#c0cbc7')
  const base = new T.PlaneGeometry(4800, 4800).translate(0, 0, -0.1)
  cityMaterials.set(surround, flat(null, '#809070'))
  cityMaterials.set(avenue, road)
  layer(skyward, base, surround, -16)
  for (const g of map.waysByKind(outer.streets, -0.03).values()) layer(skyward, g, avenue, -15)
  layer(skyward, ribbonGeometry(map.grownRing(hull, 48), 18, -0.03, 8, true), avenue, -15)
  const city = map.massGeometry(outer.buildings, 0, [], false)
  const skyline = new T.MeshBasicMaterial({ color: '#c8d6d9' })
  const skylineRoof = new T.MeshBasicMaterial({ color: '#edf3f3' })
  const skylineMats = []
  const windowMats = new Set()
  for (const [kind, g] of city.walls) {
    const muted = skyline.clone()
    skylineMats.push(muted)
    const { map: facade, surface: citySurface } = tex.facadeCanvas(kind, 81 + kind.length, 2)
    const cityGlow = windowGlowTexture(citySurface, 31 + kind.length)
    const cityWall = solid(0xffffff, {
      map: facade,
      vertexColors: true,
      emissive: 0xffffff,
      emissiveMap: cityGlow,
      emissiveIntensity: 0,
    })
    if (cityGlow) windowMats.add(cityWall)
    cityMaterials.set(muted, cityWall)
    layer(skyward, g, muted, 0, false)
  }
  cityMaterials.set(skylineRoof, solid(0xffffff, { vertexColors: true }))
  layer(skyward, city.roofs, skylineRoof, 0, false)
  await yieldFrame()

  layer(root, map.areaGeometry(boundary, -0.025, 6), lawn('#65814f', 190), -14)
  // Straddling overview-only feather belt: blends turf inward to city ground and outward to zero opacity.
  const innerFadeMat = flat(skirtTexture(0.56, true), '#d1dbd5', { transparent: true, ...facing })
  const innerFade = new T.Mesh(boundarySkirtGeometry(boundary, -28, 0.5, -0.02), innerFadeMat)
  innerFade.renderOrder = -13
  innerFade.receiveShadow = true
  innerFade.userData.overviewOnly = true
  root.add(innerFade)
  const outerFadeMat = flat(skirtTexture(0.44, false), '#7c9665', { transparent: true, ...facing })
  const outerFade = new T.Mesh(boundarySkirtGeometry(boundary, -0.5, 58, -0.02), outerFadeMat)
  outerFade.renderOrder = -13
  outerFade.receiveShadow = true
  outerFade.userData.overviewOnly = true
  root.add(outerFade)
  const areaMat = {
    lawn: lawn('#6c8c4e', 42),
    trees: lawn('#5f7245', 40),
    plaza: granite,
    parking: flat(tex.parkingTexture(77, 2)),
    water: flat(tex.waterTexture(73, 2)),
  }
  for (const [kind, g] of map.areasByKind(areas, 0.01)) layer(root, g, areaMat[kind], -12)
  layer(root, map.pavedAprons(ways, [], 0.005), pavement, -11)
  const warm = (b) => hashString('forecourt:' + b.id) % 5 < 2
  layer(
    root,
    map.pavedAprons(
      [],
      blocks.filter(warm).map((b) => b.footprint),
      0.006,
    ),
    brick,
    -10,
  )
  layer(
    root,
    map.pavedAprons([], [...detailed, ...blocks.filter((b) => !warm(b)).map((b) => b.footprint)], 0.006),
    granite,
    -10,
  )
  const contact = new T.MeshBasicMaterial({
    color: 0x132421,
    vertexColors: true,
    transparent: true,
    depthWrite: false,
  })
  layer(root, map.contactShade(rings, 0.007), contact, -9)
  const fields = map.sportsGeometry(areas, 0.012)
  layer(root, fields.stadiums, flat(tex.stadiumTexture(83, 4)), -8)
  layer(root, fields.blueCourts, flat(tex.courtTexture(true, 85, 4)), -8)
  layer(root, fields.greenCourts, flat(tex.courtTexture(false, 87, 4)), -8)
  const wayMat = {
    service_road: road,
    path: flat(tex.gravelTexture('#ccbfa8', 53, 2)),
    footway: pavement,
    pedestrian: granite,
    covered_walkway: brick,
    steps: flat(tex.stepsTexture(67, 2)),
    crossing: flat(tex.zebraTexture(71, 2)),
  }
  const details = map.roadDetails(ways, 0.02, [
    ...rings,
    ...areas.filter((a) => !['lawn', 'trees'].includes(a.kind)).map((a) => a.polygon),
  ])
  layer(root, details.verges, areaMat.lawn, -7)
  for (const [kind, g] of map.waysByKind(ways, 0.02))
    layer(root, g, wayMat[kind], kind === 'service_road' ? -4 : kind === 'crossing' ? -3 : -5)
  layer(root, details.centre, flat(tex.dashTexture(), '#f2e9c4', { alphaTest: 0.5 }), -2)
  layer(root, details.edges, flat(null, '#e6e5de'), -2)
  layer(root, details.kerbs, solid('#aba7a1', facing))
  const canopies = map.walkwayCanopies(ways, 0)
  layer(root, canopies.roofs, solid('#c9ccce', facing))
  layer(root, canopies.posts, solid('#7d8287'))
  const colored = solid(0xffffff, { vertexColors: true, ...facing })
  layer(root, map.areaEdges(areas, 0, ways), colored)
  await yieldFrame()

  const mass = map.massGeometry(blocks, 0, ways)
  for (const [kind, g] of mass.walls) {
    const { map: facade, surface } = tex.facadeCanvas(kind, 101 + kind.length, 4)
    const glow = windowGlowTexture(surface, 101 + kind.length)
    const wall = solid(0xffffff, {
      map: facade,
      vertexColors: true,
      emissive: 0xffffff,
      emissiveMap: glow,
      emissiveIntensity: 0,
    })
    if (glow) windowMats.add(wall)
    surfaces.set(wall, surface)
    layer(root, g, wall)
  }
  layer(root, mass.roofs, solid(0xffffff, { map: tex.roofTexture(89, 3), vertexColors: true }))
  layer(
    root,
    mass.pitched,
    solid(0xffffff, { map: tex.clayTileTexture(91, 3), vertexColors: true, ...facing }),
  )
  layer(root, mass.solar, solid('#273954'))
  const hallCrown = hallRoofCrown(blocks)
  layer(root, hallCrown.frames, solid('#d5dad8'))
  layer(root, hallCrown.glass, solid('#4a6d85'))
  const courts = courtFurniture(areas, ways, 0)
  const fence = fenceGeometry(boundary, ways, 0)
  for (const g of [mass.parapets, mass.plant, mass.entrances, courts.solid, fence.solid])
    layer(root, g, colored)
  layer(
    root,
    courts.fences,
    solid('#395440', { map: tex.chainLinkTexture(), ...facing, alphaTest: 0.46 }),
    0,
    false,
  )
  layer(
    root,
    fence.railings,
    solid('#46504b', { map: tex.railingTexture(), ...facing, alphaTest: 0.5 }),
    0,
    false,
  )
  await yieldFrame()
  const { lampBulbs, lampPools } = await vegetation(root, outdoor, blocks, rings, leaves)
  return {
    root,
    setLighting: lightingVariants(root, cityMaterials, surfaces, {
      surround,
      avenue,
      innerFadeMat,
      outerFadeMat,
      skylineMats,
      skylineRoof,
      windowMats,
      lampBulbs,
      lampPools,
    }),
  }
}
