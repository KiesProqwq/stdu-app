// Bundle the rendering helpers only. Keep the single Three.js instance shared with GLTFLoader.
import { build } from 'esbuild'
import { existsSync, readFileSync } from 'node:fs'
import { resolve } from 'node:path'

const sourceRoot = resolve(process.argv[2])
const entry = process.argv[3]
const sceneDir = resolve(sourceRoot, 'frontend/src/scene')
const hasTwinScene = existsSync(sceneDir)

const distLandscapeShim = (distDir) => {
  const raw = readFileSync(resolve(distDir, 'landscape.js'), 'utf8')
  const cut = raw.indexOf('async function Me(')
  if (cut < 0) throw new Error('Unsupported dist landscape.js snapshot for twin-scene fallback')
  const runtime =
    raw.slice(0, cut) +
    '\nexport { ln, cn, an, on, sn, Nt, be, me, Dt, ge, Rt, qe, te, nn, en, Qe, ze, rn, Fe, We, ae, Be, ke, Ie, le, Se, Ce, _e, Ge, ve, Ae, Oe, Le, mn, ee, dn, z, $, bt, hn, bn, yn, pn, En, xn, Re, Tn, Rn };\n'
  const shims = {
    'twin-scene/campusMap':
      'export { ln as roadLamps, cn as streetTrees, an as mapTrees, on as infillTrees, sn as treePits, Nt as MAP_SPECIES, be as convexHull, me as waysByKind, Dt as grownRing, ge as massGeometry, Rt as areaGeometry, qe as areasByKind, te as pavedAprons, nn as contactShade, en as sportsGeometry, Qe as roadDetails, ze as walkwayCanopies, rn as areaEdges } from "twin-scene:runtime"',
    'twin-scene/campusTextures':
      'export { Fe as foliageTexture, We as treeGrateTexture, ae as facadeCanvas, Be as parkingTexture, ke as waterTexture, Ie as stadiumTexture, le as courtTexture, Se as gravelTexture, Ce as stepsTexture, _e as zebraTexture, Ge as dashTexture, ve as roofTexture, Ae as clayTileTexture, Oe as chainLinkTexture, Le as railingTexture } from "twin-scene:runtime"',
    'twin-scene/siteTextures':
      'export { mn as macroTexture, ee as paverTexture, dn as withMacroTint } from "twin-scene:runtime"',
    'twin-scene/siteGeometry':
      'export { z as pointInPolygon, $ as hashString, bt as ribbonGeometry } from "twin-scene:runtime"',
    'twin-scene/campusPlanting':
      'export { hn as hedgeLines, bn as hedgeGeometry, yn as shrubs, pn as SHRUB_COLOURS } from "twin-scene:runtime"',
    'twin-scene/campusProps':
      'export { En as courtFurniture, xn as parkedCars, Re as CAR_COLOURS } from "twin-scene:runtime"',
    'twin-scene/campusBackdrop':
      'export { Tn as cityBackdrop, Rn as fenceGeometry } from "twin-scene:runtime"',
    'twin-scene/glass': `import * as THREE from 'three'
export function isGlassName(name) { return name.startsWith('M_glass') }
export function physicalGlass(mat) {
  const next = new THREE.MeshPhysicalMaterial({
    name: mat.name, color: mat.color.clone(), metalness: 0,
    roughness: Math.min(mat.roughness, 0.06), ior: 1.52,
    specularIntensity: 1, clearcoat: 0.6, clearcoatRoughness: 0.03,
    envMapIntensity: 1.4, transparent: mat.transparent, opacity: mat.opacity,
    depthWrite: !mat.transparent, side: mat.side,
  })
  next.userData = { ...mat.userData, physicalGlass: true }
  return next
}`,
  }
  return {
    name: 'dist-twin-scene',
    setup(builder) {
      builder.onResolve({ filter: /^twin-scene(\/.*|:runtime)$/ }, ({ path }) => ({
        path,
        namespace: 'twin-dist',
      }))
      builder.onLoad({ filter: /.*/, namespace: 'twin-dist' }, ({ path }) => ({
        contents: path === 'twin-scene:runtime' ? runtime : shims[path],
        loader: 'js',
        resolveDir: process.cwd(),
      }))
    },
  }
}

const plugins = [
  {
    name: 'website-three',
    setup(builder) {
      builder.onResolve({ filter: /^\.\/(three|BufferGeometryUtils)\.js$/ }, ({ path }) => ({
        path,
        external: true,
      }))
      builder.onResolve({ filter: /^three(\/.*)?$/ }, ({ path }) => {
        if (path === 'three') return { path: './three.js', external: true }
        if (path.endsWith('/BufferGeometryUtils.js'))
          return { path: './BufferGeometryUtils.js', external: true }
        // Inline optional loaders/passes, but always use the scene's instance of Three.
        return { path: resolve('node_modules', path) }
      })
    },
  },
]
if (!hasTwinScene) plugins.unshift(distLandscapeShim(sourceRoot))

const output = await build({
  entryPoints: [entry],
  ...(hasTwinScene ? { alias: { 'twin-scene': sceneDir } } : {}),
  plugins,
  bundle: true,
  format: 'esm',
  target: 'es2020',
  minify: true,
  write: false,
})
process.stdout.write(output.outputFiles[0].contents)
