package voice.core.cloudDrive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CloudDriveCookieParserTest {

  @Test
  fun parsesDomainScopedCookieWithoutPublicSuffixTable() {
    val cookie = assertNotNull(
      parseCloudDriveSetCookie(
        host = "drive-pc.quark.cn",
        header = "SID=abc123; Domain=.quark.cn; Path=/; HttpOnly",
        nowMillis = 1_000L,
      ),
    )
    assertEquals("SID", cookie.name)
    assertEquals("abc123", cookie.value)
    assertEquals(Long.MAX_VALUE, cookie.expiresAtMillis)
  }

  @Test
  fun rejectsMismatchedOrSingleLabelDomain() {
    assertNull(
      parseCloudDriveSetCookie(
        host = "drive-pc.quark.cn",
        header = "SID=abc; Domain=.baidu.com",
      ),
    )
    assertNull(
      parseCloudDriveSetCookie(
        host = "drive-pc.quark.cn",
        header = "SID=abc; Domain=cn",
      ),
    )
  }

  @Test
  fun respectsMaxAgeZeroAsExpired() {
    val cookie = assertNotNull(
      parseCloudDriveSetCookie(
        host = "pan.baidu.com",
        header = "STOKEN=; Max-Age=0; Domain=.baidu.com",
        nowMillis = 10_000L,
      ),
    )
    assertEquals(0L, cookie.expiresAtMillis)
  }

  @Test
  fun parsesPositiveMaxAge() {
    val cookie = assertNotNull(
      parseCloudDriveSetCookie(
        host = "cloud.189.cn",
        header = "COOKIE_LOGIN_USER=xyz; Max-Age=60",
        nowMillis = 10_000L,
      ),
    )
    assertEquals(70_000L, cookie.expiresAtMillis)
  }
}
