package com.saquone.notificationlistener.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DozeControllerTest {

  @Test
  fun `parseDeviceIdleEnabled mengenali 1 sebagai aktif dan 0 sebagai nonaktif`() {
    assertEquals(true, parseDeviceIdleEnabled("1"))
    assertEquals(false, parseDeviceIdleEnabled("0"))
    assertEquals(true, parseDeviceIdleEnabled("  1 \n"))
    assertEquals(false, parseDeviceIdleEnabled("  0 \n"))
  }

  @Test
  fun `parseDeviceIdleEnabled membaca baris terakhir bila ada output tambahan`() {
    assertEquals(false, parseDeviceIdleEnabled("info\n0\n"))
    assertEquals(true, parseDeviceIdleEnabled("warning\n1"))
  }

  @Test
  fun `parseDeviceIdleEnabled mengembalikan null untuk output tidak dikenal`() {
    assertNull(parseDeviceIdleEnabled(""))
    assertNull(parseDeviceIdleEnabled("   \n  "))
    assertNull(parseDeviceIdleEnabled("error: permission denied"))
  }
}
