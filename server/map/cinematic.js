import { HalfFloatType } from 'three'
import { N8AOPostPass } from 'n8ao'
import {
  EffectComposer,
  RenderPass,
  EffectPass,
  BloomEffect,
  SMAAEffect,
  ToneMappingEffect,
  ToneMappingMode,
  VignetteEffect,
} from 'postprocessing'

// Mirror campus-twin's photo preset. ACES runs once after light and bloom are composed.
export function createEffects(renderer, scene, camera, invalidate) {
  const composer = new EffectComposer(renderer, { multisampling: 0, frameBufferType: HalfFloatType })
  try {
    composer.addPass(new RenderPass(scene, camera))
    const ao = new N8AOPostPass(scene, camera)
    ao.setQualityMode('High')
    Object.assign(ao.configuration, {
      aoRadius: 1.1,
      distanceFalloff: 1.2,
      intensity: 3.5,
      halfRes: true,
      gammaCorrection: false,
    })
    composer.addPass(ao)
    const bloom = new BloomEffect({
      intensity: 0.2,
      luminanceThreshold: 1,
      luminanceSmoothing: 0.25,
      mipmapBlur: true,
    })
    const smaa = new SMAAEffect()
    smaa.addEventListener('load', invalidate)
    const vignette = new VignetteEffect({ offset: 0.32, darkness: 0.38 })
    composer.addPass(
      new EffectPass(
        camera,
        bloom,
        smaa,
        new ToneMappingEffect({ mode: ToneMappingMode.ACES_FILMIC }),
        vignette,
      ),
    )
    composer.setMood = (indoor, night = 0) => {
      bloom.intensity = indoor ? 0.03 : 0.2 + night * 0.16
      bloom.luminanceMaterial.threshold = indoor ? 1.3 : 1 - night * 0.14
      ao.configuration.aoRadius = indoor ? 0.85 : 1.1
      ao.configuration.intensity = indoor ? 4.2 : 3.5 - night * 0.6
      vignette.darkness = indoor ? 0.22 : 0.38 + night * 0.1
    }
    composer.setIndoor = (indoor) => composer.setMood(indoor, 0)
    return composer
  } catch (error) {
    composer.dispose()
    throw error
  }
}
