package com.saquone.notificationlistener.ui

import com.saquone.notificationlistener.data.GatewayEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regresi untuk crash nyata: membuka tab Aplikasi langsung menutup aplikasi dengan
 *
 *   IllegalArgumentException: Key "com.android.shell" was already used.
 *   If you are using LazyColumn/Row please make sure you provide a unique key for each item.
 *
 * Penyebabnya dua gateway yang mengklaim package yang sama. Katalog datang dari jaringan, jadi
 * keunikan package TIDAK boleh diasumsikan.
 */
class BuildGatewayAppsTest {

  private fun gateway(
    key: String,
    label: String,
    packages: List<String>,
    verified: Boolean = false,
  ) = GatewayEntity(
    key = key,
    label = label,
    packages = packages,
    patterns = emptyList(),
    verified = verified,
    syncedAt = 0L,
  )

  private val installed = setOf("com.bukalapak.mitra", "com.android.shell")

  private fun label(pkg: String) = if (pkg in installed) "Label $pkg" else null

  @Test
  fun `package yang diklaim dua gateway hanya muncul sekali`() {
    val gateways =
      listOf(
        gateway("shell-test", "Shell Test", listOf("com.android.shell")),
        gateway("mitra-bukalapak", "Mitra Bukalapak", listOf("com.bukalapak.mitra", "com.android.shell")),
      )

    val apps = buildGatewayApps(gateways, emptySet(), ::label)

    assertEquals(2, apps.size)
    assertEquals(listOf("com.android.shell", "com.bukalapak.mitra"), apps.map { it.packageName }.sorted())
    // Inilah yang dulu melempar IllegalArgumentException di LazyColumn.
    assertEquals(apps.size, apps.map { it.packageName }.distinct().size)
  }

  @Test
  fun `gateway verified didahulukan saat package diklaim keduanya`() {
    val gateways =
      listOf(
        gateway("tebakan", "Pola Tebakan", listOf("com.bukalapak.mitra"), verified = false),
        gateway("mitra-bukalapak", "Mitra Bukalapak", listOf("com.bukalapak.mitra"), verified = true),
      )

    val apps = buildGatewayApps(gateways, emptySet(), ::label)

    assertEquals(1, apps.size)
    assertEquals("Mitra Bukalapak", apps.single().gatewayLabel)
    assertTrue(apps.single().verified)
  }

  @Test
  fun `urutan katalog dipertahankan saat status verified sama`() {
    val gateways =
      listOf(
        gateway("a", "Gateway A", listOf("com.bukalapak.mitra")),
        gateway("b", "Gateway B", listOf("com.bukalapak.mitra")),
      )

    assertEquals("Gateway A", buildGatewayApps(gateways, emptySet(), ::label).single().gatewayLabel)
  }

  @Test
  fun `package yang tidak terpasang ditandai dan tetap muncul`() {
    val gateways = listOf(gateway("ovo", "OVO", listOf("ovo.id")))

    val apps = buildGatewayApps(gateways, emptySet(), ::label)

    assertEquals(1, apps.size)
    assertEquals(false, apps.single().installed)
    assertEquals("OVO", apps.single().label)
  }

  @Test
  fun `yang sedang dipantau diurutkan paling atas`() {
    val gateways =
      listOf(
        gateway("ovo", "OVO", listOf("ovo.id")),
        gateway("mitra-bukalapak", "Mitra Bukalapak", listOf("com.bukalapak.mitra")),
      )

    val apps = buildGatewayApps(gateways, setOf("ovo.id"), ::label)

    assertEquals("ovo.id", apps.first().packageName)
    assertTrue(apps.first().watched)
  }

  @Test
  fun `satu gateway dengan banyak package menghasilkan satu baris per package`() {
    val gateways =
      listOf(
        gateway("shopeepay", "ShopeePay Merchant", listOf("com.shopeepay.merchant.id", "com.shopee.mitra.id")),
      )

    val apps = buildGatewayApps(gateways, emptySet(), ::label)

    assertEquals(2, apps.size)
  }

  @Test
  fun `katalog kosong tidak menghasilkan baris`() {
    assertTrue(buildGatewayApps(emptyList(), emptySet(), ::label).isEmpty())
  }
}
