package com.saquone.notificationlistener.data

import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Menguji keandalan [Outbox.flush] terhadap skenario layar mati:
 * - event baru masuk saat HTTP POST sebelumnya masih berjalan tetap langsung ikut terkirim
 * - event yang gagal jaringan tidak memicu loop tanpa akhir dan melapor [FlushReport.hasFailures]
 * - dua jalur flush bersamaan (direct flush + WorkManager) tidak mengirim webhook duplikat
 */
class OutboxFlushTest {

  private val configured = Endpoint("http://192.168.1.10:8080/notification", "secret")

  @Test
  fun `notifikasi yang masuk saat POST sedang berjalan ikut terkuras di siklus yang sama`() = runBlocking {
    val dao = FakeEventDao()
    val firstId = dao.insert(event("Rp1.000", postedAt = 1L))
    var injectedSecond = false
    val postedIds = mutableListOf<Long>()

    val outbox =
      Outbox(dao, endpointProvider = { configured }) { _, e ->
        postedIds.add(e.id)
        if (e.id == firstId && !injectedSecond) {
          injectedSecond = true
          // Simulasi notifikasi kedua masuk ke Room tepat saat HTTP POST pertama berlangsung.
          dao.insertSync(event("Rp2.000", postedAt = 2L))
        }
        200 to """{"matched":true,"verified":true,"charge_id":${e.id}}"""
      }

    val report = outbox.flush()

    assertEquals(2, report.sent)
    assertEquals(0, report.failed)
    assertFalse(report.hasFailures)
    assertEquals(2, postedIds.size)
    assertTrue(dao.pending().isEmpty())
  }

  @Test
  fun `event yang gagal IOException dicoba sekali per siklus lalu melapor hasFailures untuk retry`() = runBlocking {
    val dao = FakeEventDao()
    dao.insert(event("Rp5.000", postedAt = 1L))
    val attempts = AtomicInteger(0)

    val outbox =
      Outbox(dao, endpointProvider = { configured }) { _, _ ->
        attempts.incrementAndGet()
        throw IOException("jaringan mati")
      }

    val report = outbox.flush()

    assertEquals(0, report.sent)
    assertEquals(1, report.failed)
    assertTrue(report.hasFailures)
    assertEquals(1, attempts.get())
    val stored = dao.pending().single()
    assertEquals(Event.FAILED, stored.status)
    assertEquals(1, stored.attempts)
  }

  @Test
  fun `dua flush bersamaan diserialisasi mutex sehingga tidak mengirim duplikat`() = runBlocking {
    val dao = FakeEventDao()
    dao.insert(event("Rp7.500", postedAt = 1L))
    val enteredPost = CompletableDeferred<Unit>()
    val releasePost = CompletableDeferred<Unit>()
    val postedIds = CopyOnWriteArrayList<Long>()

    val outbox =
      Outbox(dao, endpointProvider = { configured }) { _, e ->
        postedIds.add(e.id)
        enteredPost.complete(Unit)
        runBlocking { releasePost.await() }
        200 to """{"matched":true,"verified":false}"""
      }

    val first = async(Dispatchers.Default) { outbox.flush() }
    enteredPost.await()
    val second = async(Dispatchers.Default) { outbox.flush() }
    releasePost.complete(Unit)

    val r1 = first.await()
    val r2 = second.await()

    assertEquals(1, postedIds.size)
    assertEquals(1, r1.sent + r2.sent)
    assertEquals(0, r1.failed + r2.failed)
  }

  @Test
  fun `endpoint kosong tidak mengirim apa pun dan mengembalikan skippedNotConfigured`() = runBlocking {
    val dao = FakeEventDao()
    dao.insert(event("Rp1.000", postedAt = 1L))
    var called = false

    val outbox =
      Outbox(dao, endpointProvider = { Endpoint("", "") }) { _, _ ->
        called = true
        200 to "{}"
      }

    val report = outbox.flush()

    assertTrue(report.skippedNotConfigured)
    assertFalse(report.hasFailures)
    assertFalse(called)
    assertEquals(1, dao.pending().size)
  }

  private fun event(text: String, postedAt: Long) =
    Event(pkg = "id.dana", title = "Pembayaran Masuk", text = text, postedAt = postedAt)

  private class FakeEventDao : EventDao {
    private val seq = AtomicLong(1L)
    private val rows = mutableListOf<Event>()

    @Synchronized
    fun insertSync(e: Event): Long {
      if (rows.any { it.pkg == e.pkg && it.text == e.text && it.postedAt == e.postedAt }) return -1L
      val id = seq.getAndIncrement()
      rows.add(e.copy(id = id))
      return id
    }

    override suspend fun insert(e: Event): Long = insertSync(e)

    override suspend fun pending(): List<Event> =
      synchronized(this) {
        rows.filter { it.status == Event.PENDING || it.status == Event.FAILED }.sortedBy { it.postedAt }.take(50)
      }

    override suspend fun markSent(id: Long, verified: Boolean, chargeId: Long?) =
      synchronized(this) {
        val idx = rows.indexOfFirst { it.id == id }
        if (idx >= 0) {
          rows[idx] = rows[idx].copy(status = Event.SENT, lastError = null, verified = verified, chargeId = chargeId)
        }
      }

    override suspend fun markFailed(id: Long, error: String) =
      synchronized(this) {
        val idx = rows.indexOfFirst { it.id == id }
        if (idx >= 0) {
          val prev = rows[idx]
          rows[idx] = prev.copy(status = Event.FAILED, attempts = prev.attempts + 1, lastError = error)
        }
      }

    override fun recent(): Flow<List<Event>> = emptyFlow()

    override fun recentPaged(limit: Int): Flow<List<Event>> = emptyFlow()

    override fun pendingCount(): Flow<Int> = emptyFlow()

    override suspend fun purgeSent(before: Long) {
      synchronized(this) { rows.removeAll { it.status == Event.SENT && it.postedAt < before } }
    }

    override suspend fun purgeUnmatchedPackages(activePackages: List<String>) {
      synchronized(this) { rows.removeAll { it.pkg !in activePackages } }
    }

    override suspend fun clear() {
      synchronized(this) { rows.clear() }
    }
  }
}
