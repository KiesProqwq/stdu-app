package top.kiespro.stdu.data.campusnet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PanabitCryptoTest {

    private val fixedIv = PanabitCrypto.fromHex("00112233445566778899aabbccddeeff")

    // 所有测试向量均为合成占位字符串，并与 Node.js crypto (AES-128-ECB/CBC + CryptoJS ZeroPadding) 逐字节对齐。
    private val nodeVerifiedVectors = listOf(
        Triple("", "", "v2:00112233445566778899aabbccddeeff:"),
        Triple(
            "a",
            "de285293616f1c8a2076a0cd414f8a96",
            "v2:00112233445566778899aabbccddeeff:dae75e4bd358704da57959be0303edad",
        ),
        Triple(
            "20260001",
            "3777473e68728d002744eb95b347b9db",
            "v2:00112233445566778899aabbccddeeff:2765161467cece9a1cc6f1d78b1b9a06",
        ),
        Triple(
            "123456789012345",
            "bbba7b03f7b4479a7599c3403baba9b8",
            "v2:00112233445566778899aabbccddeeff:4feaa5b4810c327d00dfebfeebc4d7eb",
        ),
        Triple(
            "1234567890123456",
            "97641279b93b2ea78121f294e0d7a3d5",
            "v2:00112233445566778899aabbccddeeff:e3a7e1472bce4d02bf8d85a6d89e4c21",
        ),
        Triple(
            "12345678901234567",
            "97641279b93b2ea78121f294e0d7a3d5fa70259f2644ad35f82acd3d1f665ac5",
            "v2:00112233445566778899aabbccddeeff:e3a7e1472bce4d02bf8d85a6d89e4c21c1ed8f77b1be68b4c37dfb8f357b3bd0",
        ),
        Triple(
            "12345678901234567890123456789012",
            "97641279b93b2ea78121f294e0d7a3d55406517e69f44746eb555b9ad8937bd3",
            "v2:00112233445566778899aabbccddeeff:e3a7e1472bce4d02bf8d85a6d89e4c21aedc6041c8f539c51e2f95620f43f99f",
        ),
        Triple(
            "Pass@1234#",
            "ac518912e00ca75610b95385d85450ae",
            "v2:00112233445566778899aabbccddeeff:fbc5205da69514601b6b8c338412a84e",
        ),
        Triple(
            "铁大校园网",
            "d596ddeef2f521b46343712f597ebc9c",
            "v2:00112233445566778899aabbccddeeff:e1a33c131e2461456a7ffec7b4caef68",
        ),
    )

    @Test
    fun encryptV1_matchesNodeAes128EcbZeroPaddingVectors() {
        for ((plain, expectedV1, _) in nodeVerifiedVectors) {
            val actual = PanabitCrypto.encryptV1(plain)
            assertEquals("encryptV1 mismatch for '$plain'", expectedV1, actual)
            assertEquals("decryptV1 round-trip failed for '$plain'", plain, PanabitCrypto.decryptV1(actual))
        }
    }

    @Test
    fun encryptV2_matchesNodeAes128CbcZeroPaddingVectors() {
        for ((plain, _, expectedV2) in nodeVerifiedVectors) {
            val actual = PanabitCrypto.encryptV2(plain, fixedIv)
            assertEquals("encryptV2 mismatch for '$plain'", expectedV2, actual)
            assertEquals("decryptV2 round-trip failed for '$plain'", plain, PanabitCrypto.decryptV2(actual))
        }
    }

    @Test
    fun zeroPad_matchesCryptoJsBlockBoundaries() {
        assertEquals(0, PanabitCrypto.zeroPad(ByteArray(0)).size)
        assertEquals(16, PanabitCrypto.zeroPad(ByteArray(1)).size)
        assertEquals(16, PanabitCrypto.zeroPad(ByteArray(15)).size)
        assertEquals(16, PanabitCrypto.zeroPad(ByteArray(16)).size)
        assertEquals(32, PanabitCrypto.zeroPad(ByteArray(17)).size)
        assertEquals(32, PanabitCrypto.zeroPad(ByteArray(32)).size)
    }

    @Test
    fun encryptV2_usesRandomIvByDefaultAndProducesValidV2Format() {
        val first = PanabitCrypto.encryptV2("20260001")
        val second = PanabitCrypto.encryptV2("20260001")
        assertTrue(first.startsWith("v2:"))
        assertNotEquals(first, second)
        val parts = first.split(":")
        assertEquals(3, parts.size)
        assertEquals(32, parts[1].length)
        assertEquals(32, parts[2].length)
        assertEquals("20260001", PanabitCrypto.decryptV2(first))
        assertEquals("20260001", PanabitCrypto.decryptV2(second))
    }

    @Test
    fun invalidInputs_throwIllegalArgument() {
        try {
            PanabitCrypto.encryptV2("abc", ByteArray(8))
            fail("Expected IllegalArgumentException for short IV")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        try {
            PanabitCrypto.decryptV1("abcd")
            fail("Expected IllegalArgumentException for non-block ciphertext")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}
