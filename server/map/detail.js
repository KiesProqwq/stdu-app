import * as T from 'three'
import { KTX2Loader } from 'three/examples/jsm/loaders/KTX2Loader.js'
import { RGBELoader } from 'three/examples/jsm/loaders/RGBELoader.js'
import { isGlassName, physicalGlass } from 'twin-scene/glass'

// One transcoder pool across buildings and both full-quality modes.
export async function detailKit(renderer, loader) {
  const ktx = new KTX2Loader()
    .setTranscoderPath(new URL('./', import.meta.url).href)
    .setWorkerLimit(2)
    .detectSupport(renderer)
  loader.setKTX2Loader(ktx)
  try {
    await ktx.init()
  } catch (error) {
    ktx.dispose()
    throw error
  }
  const glass = new WeakMap()
  const originals = new WeakMap()
  return {
    async load(url) {
      const gltf = await loader.loadAsync(url)
      // GLTFLoader can resolve a model with null samplers after a decoder error.
      const maps = await gltf.parser.getDependencies('texture')
      if (!maps.length || maps.some((map) => !map?.image)) throw new Error('Incomplete model textures')
      gltf.scene.traverse((obj) => {
        if (!obj.isMesh) return
        const mat = obj.material
        originals.set(obj, mat)
        if (isGlassName(mat.name) && !glass.has(mat)) glass.set(mat, physicalGlass(mat))
        obj.castShadow = !mat.transparent
        if (mat.transparent) mat.depthWrite = false
      })
      return gltf.scene
    },
    apply(obj, ultra) {
      const mat = originals.get(obj)
      if (mat) obj.material = ultra && glass.has(mat) ? glass.get(mat) : mat
    },
  }
}

export async function daylight() {
  const sky = await new RGBELoader().loadAsync(new URL('./sky.hdr', import.meta.url).href)
  sky.mapping = T.EquirectangularReflectionMapping
  return sky
}
