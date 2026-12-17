package top.kiespro.stdu.data.network

import java.io.IOException

/** 门户在外网环境下触发 wengine-auth/human-verify 人机校验时抛出的专用异常。 */
class PortalHumanVerifyException(message: String) : IOException(message)
