package io.github.thiesi.chitchat.core.push

import com.google.crypto.tink.apps.fixed_webpush.WebPushHybridEncrypt
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class PushLocalTest {
    private val origin = "https://chat.example"
    private val vault = MemoryPushVault()
    private val connector = RecordingConnector()
    private var cancels = 0
    private val local = PushLocal(vault, connector) { cancels++ }
    private val keys = VaultKeyManager(vault)

    @Test fun createdRecordIsValidAndNeverPrintsItsKeys() {
        val record = PushRecord.create(origin, 7, 100)
        assertTrue(record.valid())
        assertEquals("PushRecord", record.toString())
        val point = PushRecord.decode(record.publicKey)!!
        assertEquals(65, point.size); assertEquals(4.toByte(), point[0])
        assertNotEquals(PushRecord.create(origin, 7, 100).instance, record.instance)
    }

    private class MemoryResume : PushResumeStore {
        var note: PushResume? = null
        override fun read() = note
        override fun save(note: PushResume) { this.note = note }
        override fun clear() { note = null }
    }
    private val note = MemoryResume()
    private var app: String? = "org.delivery"
    private fun noted() = PushLocal(vault, connector, note, { app }) {}
    private fun PushLocal.on(user: Long, at: Long = 100): PushRecord {
        sessionChanged(origin, user, at)
        return prepare(origin, user)!!.also { assertTrue(adopt(it.instance, PushRegistration(9, "bind"))) }
    }

    /** #437: the keys never outlive the sign-in. Only that notifications were on, for whom and through which app, does. */
    @Test fun anExpiredSignInKeepsTheChoiceAndNothingElse() {
        val local = noted(); local.on(7)
        assertNull("Nothing to set up again while it's on", local.resumable(origin, 7))
        local.expired(origin, 7)
        assertNull(vault.record); assertEquals(1, connector.unregistered.size)
        assertEquals("org.delivery", local.resumable(origin, 7)!!.distributor)
        assertNull(local.resumable(origin, 8)); assertNull(local.resumable("https://other.example", 7))
        local.sessionChanged(origin, null, null) // The signed-out page, or the second step.
        local.sessionChanged(origin, 7, 200)
        assertNotNull(local.resumable(origin, 7))
        local.prepare(origin, 7)
        assertNull("Set up once, whoever asked for it", note.note)
    }

    @Test fun aNewSignInOfTheSameAccountKeepsTheChoiceAndAnyoneElseDropsIt() {
        val local = noted(); local.on(7)
        local.sessionChanged(origin, 7, 200) // A changed password.
        assertNull(vault.record); assertNotNull(local.resumable(origin, 7))
        local.sessionChanged(origin, 8, 300)
        assertNull(note.note)
        local.on(8, 300); local.sessionChanged(origin, 9, 400)
        assertNull("Another account's choice isn't theirs", note.note)
        local.on(9, 400); local.sessionChanged("https://other.example", null, null)
        assertNull(note.note)
    }

    @Test fun signingOutTurningOffAndAFailedSetupKeepNoChoice() {
        val local = noted()
        local.on(7); local.retire(origin, 7); assertNull(note.note)
        local.on(7); local.turnOff(); assertNull(note.note)
        local.on(7); local.expired(origin, 7); assertNotNull(note.note)
        local.retire(origin, 7); assertNull("Signed out after all", note.note)
        local.on(7).let { local.endpointFailed(it.instance, PushPhoneStatus.Unconfirmed) }
        assertTrue(local.stopsForGood()); assertFalse(local.status.value.comesBack)
        local.expired(origin, 7); assertNull(note.note)
        local.on(7); assertFalse(local.stopsForGood()); assertTrue(local.status.value.comesBack)
        app = null; assertTrue(local.stopsForGood())
        local.expired(origin, 7); assertNull(note.note)
    }

    @Test fun keyManagerOpensAWebPushMessageOnlyForItsOwnInstance() {
        val record = prep(7)
        val sealed = WebPushHybridEncrypt.Builder()
            .withAuthSecret(PushRecord.decode(record.auth))
            .withRecipientPublicKey(PushRecord.decode(record.publicKey))
            .build().encrypt("fixture payload".encodeToByteArray(), null)
        assertEquals("fixture payload", keys.decrypt(record.instance, sealed)!!.decodeToString())
        assertNull(keys.decrypt("another-instance", sealed))
        assertEquals(record.publicKey, keys.getPublicKeySet(record.instance)!!.pubKey)
        assertEquals(record.auth, keys.getPublicKeySet(record.instance)!!.auth)
        assertTrue(keys.exists(record.instance))
        keys.generate("another-instance")
        assertFalse("Keys are never minted for an instance we didn't create", keys.exists("another-instance"))
        assertNull(keys.getPublicKeySet("another-instance"))
    }

    @Test fun retireWipesKeysUnregistersAndCancelsNotifications() {
        val record = prep(7)
        assertTrue(local.adopt(record.instance, PushRegistration(9, "bind")))
        assertEquals(PushPhoneStatus.On, local.status.value)
        assertEquals(9L, local.retire(origin, 7))
        assertNull(vault.record)
        assertFalse(keys.exists(record.instance))
        assertEquals(listOf(record.instance), connector.unregistered)
        assertEquals(1, cancels)
        assertEquals(PushPhoneStatus.Off, local.status.value)
    }

    @Test fun retireForAnotherAccountStillWipesButRevokesNothing() {
        val record = prep(7)
        local.adopt(record.instance, PushRegistration(9, null))
        assertNull(local.retire(origin, 8))
        assertNull(local.retire("https://other.example", 7))
        assertNull(vault.record)
    }

    @Test fun unreadableRecordDropsEveryConnectorRegistration() {
        prep(7)
        vault.failReads = true
        val clears = vault.clears
        assertNull(local.retire(origin, 7))
        assertEquals(1, connector.unregisteredAll)
        assertEquals(clears + 1, vault.clears)
    }

    @Test fun clearFailureNeverStopsTheRestOfTheCleanup() {
        val record = prep(7)
        vault.failClears = true
        local.retire(origin, 7)
        assertEquals(listOf(record.instance), connector.unregistered)
        assertEquals(1, cancels)
    }

    @Test fun lateServerAnswerCannotReviveARetiredRegistration() {
        val first = prep(7)
        local.retire(origin, 7)
        val second = prep(7)
        assertNotEquals(first.instance, second.instance)
        assertFalse(local.adopt(first.instance, PushRegistration(9, null)))
        assertNull(vault.record!!.registrationId)
    }

    @Test fun aRecordLivesExactlyAsLongAsItsLoginSession() {
        val first = prep(7)
        local.sessionChanged(origin, 7, 100) // The same saved session restored or revalidated.
        assertEquals(first.instance, vault.record!!.instance)
        assertEquals(first.instance, prep(7).instance)
        local.sessionChanged(origin, 7, 200) // Same account, new login session.
        assertNull(vault.record)
        assertEquals(listOf(first.instance), connector.unregistered)
        val second = prep(7, 200)
        local.sessionChanged(origin, 8, 300) // Another account.
        assertNull(vault.record)
        assertEquals(listOf(first.instance, second.instance), connector.unregistered)
        prep(8, 300)
        local.sessionChanged(origin, null, null) // Anonymous, guest or pending MFA: no account session.
        assertNull(vault.record)
    }

    @Test fun prepareNeedsTheMatchingPublishedSession() {
        assertNull(local.prepare(origin, 7))
        local.sessionChanged(origin, 7, 100)
        assertNull(local.prepare(origin, 8))
        assertNull(local.prepare("https://other.example", 7))
        assertEquals(100L, local.prepare(origin, 7)!!.signedInAt)
    }

    @Test fun forgetOnlyTouchesTheMatchingInstance() {
        val record = prep(7)
        assertNull(local.forget("another-instance", PushPhoneStatus.Off))
        assertNotNull(vault.record)
        assertEquals(record.instance, local.forget(record.instance, PushPhoneStatus.DistributorFailed(DistributorFailure.NETWORK))!!.instance)
        assertNull(vault.record)
        assertEquals(PushPhoneStatus.DistributorFailed(DistributorFailure.NETWORK), local.status.value)
        assertTrue("Forgetting is local: the distributor already dropped it", connector.unregistered.isEmpty())
    }

    @Test fun aColdStartShowsOnOnlyForAConfirmedCurrentEndpoint() {
        val record = prep(7)
        fun coldStatus(saved: PushRecord): PushPhoneStatus {
            vault.record = saved
            return PushLocal(vault, connector) {}.also { it.record() }.status.value
        }
        assertEquals(PushPhoneStatus.Waiting, coldStatus(record))
        assertEquals(PushPhoneStatus.On, coldStatus(record.copy(12, null, confirmed = true)))
        assertEquals("A registration id alone is no confirmed current subscription",
            PushPhoneStatus.Waiting, coldStatus(record.copy(12, null, confirmed = false)))
        assertEquals(PushPhoneStatus.NeedsSetup, coldStatus(record.copy(12, null, confirmed = true, needsSetup = true)))
        // #433: an address held for its session (a cold process, or a busy one) reads Finishing, never Waiting or On.
        val held = "https://push.example/held"
        assertEquals(PushPhoneStatus.Finishing, coldStatus(record.copy(pendingEndpoint = held)))
        assertEquals(PushPhoneStatus.Finishing, coldStatus(record.copy(12, null, pendingEndpoint = held, confirmed = false)))
        assertEquals(PushPhoneStatus.NeedsSetup, coldStatus(record.copy(pendingEndpoint = held, needsSetup = true)))
    }

    @Test fun anEndpointInFlightReadsNeedsSetupAfterARestart() {
        val record = prep(7)
        local.adopt(record.instance, PushRegistration(12, null))
        val endpoint = "https://push.example/held"
        assertTrue(local.endpointHeld(record.instance, endpoint)) // Held for its session first (#433).
        assertEquals(PushPhoneStatus.Finishing, local.status.value)
        assertEquals(PushPhoneStatus.Finishing, PushLocal(vault, connector) {}.also { it.record() }.status.value)
        assertNotNull(local.sending(record.instance, endpoint)) // Being sent when the process died.
        assertEquals("The line stays while the one request is in flight", PushPhoneStatus.Finishing, local.status.value)
        assertNull(vault.record!!.pendingEndpoint)
        assertEquals(PushPhoneStatus.NeedsSetup, PushLocal(vault, connector) {}.also { it.record() }.status.value)
        assertNull("Never sent twice", local.sending(record.instance, endpoint))
    }

    /** #433 (TL condition 2): an answer to an older address never overrides a newer one, held or refused. */
    @Test fun anAnswerForAnOlderAddressKeepsTheNewerOnesState() {
        val record = prep(7)
        assertTrue(local.endpointHeld(record.instance, "https://push.example/a"))
        val a = local.sending(record.instance, "https://push.example/a")!!
        assertTrue(local.endpointHeld(record.instance, "https://push.example/b"))
        assertTrue(local.adopt(record.instance, PushRegistration(12, "bind"), sentAt = a))
        assertEquals("https://push.example/b", vault.record!!.pendingEndpoint)
        assertEquals(12L, vault.record!!.registrationId)
        assertFalse(vault.record!!.confirmed)
        assertEquals(PushPhoneStatus.Finishing, local.status.value)
        // B goes out next; a failure of A arriving now (a different order) changes nothing either.
        val b = local.sending(record.instance, "https://push.example/b")!!
        local.endpointFailed(record.instance, PushPhoneStatus.Unconfirmed, sentAt = a)
        assertEquals(PushPhoneStatus.Finishing, local.status.value)
        assertTrue(local.adopt(record.instance, PushRegistration(13, null), sentAt = b))
        assertEquals(PushPhoneStatus.On, local.status.value)
        assertTrue(vault.record!!.confirmed)
        // A refused newer address: the older request's answer keeps the refusal, never On.
        assertTrue(local.endpointHeld(record.instance, "https://push.example/c"))
        val c = local.sending(record.instance, "https://push.example/c")!!
        local.endpointRefused(record.instance)
        local.adopt(record.instance, PushRegistration(14, null), sentAt = c)
        assertEquals(PushPhoneStatus.Refused(PushSubscribeRefusal.DESTINATION), local.status.value)
        assertTrue(vault.record!!.needsSetup)
        assertFalse(vault.record!!.confirmed)
    }

    /** #433 (TL condition 3): a sealed write that fails reads Needs setup; nothing is held or sent. */
    @Test fun aFailedSealedWriteReadsNeedsSetupAndHoldsNothing() {
        val record = prep(7)
        vault.failSaves = true
        assertFalse(local.endpointHeld(record.instance, "https://push.example/held"))
        assertEquals(PushPhoneStatus.NeedsSetup, local.status.value)
        vault.failSaves = false
        assertTrue(local.endpointHeld(record.instance, "https://push.example/held"))
        vault.failSaves = true
        assertNull("Not sent without the in-flight mark", local.sending(record.instance, "https://push.example/held"))
        assertEquals(PushPhoneStatus.NeedsSetup, local.status.value)
    }

    @Test fun turningOnAgainClearsARecordedFailure() {
        val record = prep(7)
        local.endpointFailed(record.instance, PushPhoneStatus.Unconfirmed)
        assertEquals(PushPhoneStatus.Unconfirmed, local.status.value)
        assertTrue(vault.record!!.needsSetup)
        local.restart(record.instance)
        assertFalse(vault.record!!.needsSetup)
        assertEquals(PushPhoneStatus.Waiting, local.status.value)
    }

    @Test fun malformedRecordsAreRejected() {
        val record = PushRecord.create(origin, 7, 100)
        assertFalse(PushRecord("http://chat.example", 7, 100, record.instance, record.privateKey, record.publicKey, record.auth).valid())
        assertFalse(PushRecord(origin, 7, 100, record.instance, record.privateKey, record.publicKey, record.auth, binding = "has space").valid())
        assertFalse(PushRecord(origin, 7, 100, record.instance, record.privateKey, record.auth, record.auth).valid())
        assertFalse(PushRecord(origin, 7, 100, record.instance, record.privateKey, record.publicKey, record.auth, registrationId = 0).valid())
    }

    private fun prep(userId: Long, signedInAt: Long = 100): PushRecord {
        local.sessionChanged(origin, userId, signedInAt)
        return local.prepare(origin, userId)!!
    }

    private class MemoryPushVault : PushVault {
        var record: PushRecord? = null
        var failReads = false
        var failClears = false
        var failSaves = false
        var clears = 0
        override fun read(): PushRecord? { if (failReads) throw IOException("fixture"); return record }
        override fun save(record: PushRecord) { if (failSaves) throw IOException("fixture"); this.record = record }
        override fun clear() { clears++; if (failClears) throw IOException("fixture"); record = null }
    }

    private class RecordingConnector : PushConnector {
        val registered = mutableListOf<String>()
        val unregistered = mutableListOf<String>()
        var unregisteredAll = 0
        override fun register(instance: String, vapidKey: String) { registered += instance }
        override fun unregister(instance: String) { unregistered += instance }
        override fun unregisterAll() { unregisteredAll++ }
    }
}
