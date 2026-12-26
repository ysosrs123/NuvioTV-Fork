package com.nuvio.tv.core.sync

import android.content.Context
import android.os.SystemClock
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.ProfileDataStore
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.UserProfile
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.result.PostgrestResult
import io.github.jan.supabase.serializer.KotlinXSerializer
import io.ktor.http.Headers
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

/** Actual ProfileSyncService -> cached PostgrestResult/serializer -> actual
 * ProfileDataStore normalization/serialization/edit. Auth and RPC are controlled
 * dependencies; the DataStore core is isolated memory with explicit admission.
 * This does not establish Auth observer or on-disk/global lifecycle ownership.
 */
class ProfilePullUserOwnershipSchedulingTest {
    // Identical-user signout/recreation requires an account generation and
    // is outside this scoped class.
    private class MemoryPrefs:DataStore<Preferences> {
        val values=MutableStateFlow(emptyPreferences())
        val mutex=Mutex()
        var entered:CompletableDeferred<Unit>?=null
        override val data:Flow<Preferences> get()=values
        override suspend fun updateData(transform:suspend (Preferences)->Preferences):Preferences {
            entered?.complete(Unit)
            return mutex.withLock { coroutineContext.ensureActive();transform(values.value).also { values.value=it } }
        }
    }
    private data class Reply(val result:CompletableDeferred<String> = CompletableDeferred())
    private class Fixture {
        var lastAccount:String?="old-account"
        val authState=MutableStateFlow<AuthState>(AuthState.FullAccount("old-account","old@example.invalid"))
        val auth=mockk<AuthManager>(relaxed=true)
        val rpc=mockk<Postgrest>()
        val requests=Channel<Reply>(Channel.UNLIMITED)
        val replies=mutableListOf<Reply>()
        val calls=AtomicInteger()
        val listChanges=MutableStateFlow(0L)
        val sent=mutableListOf<List<Pair<Int,String>>>()
        val dataRemoved=mutableListOf<Int>()
        var offline=false
        var beforeSend:suspend ()->Unit={}
        suspend fun change(id:Int,name:String) { store.upsertProfile(UserProfile(id=id,name=name,avatarColorHex="#1E88E5"));listChanges.value++ }
        suspend fun remove(id:Int) { store.deleteProfile(id);listChanges.value++ }
        suspend fun unsent()=store.profilesWithUnsent("old-account").second
        fun names()=currentProfiles().associate { it.id to it.name }
        val memory=MemoryPrefs()
        val context=mockk<Context>(relaxed=true)
        val store:ProfileDataStore
        val service:ProfileSyncService
        val profiles:ProfileManager
        var immediate:String?=null
        var nonCooperativeReply=false
        init {
            every { auth.authState } returns authState
            every { context.applicationContext } returns context
            every { context.filesDir } returns File(System.getProperty("nuvio.account.evidence") ?: System.getProperty("java.io.tmpdir"),"unused-profile-delegate")
            every { context.getString(any(),*anyVararg()) } returns "Primary"
            every { context.getSharedPreferences("account_pending_changes",any()) } returns mockk(relaxed=true) { every { getString("lastAccount",any()) } answers { lastAccount } }
            store=ProfileDataStore(context,Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build())
            store.javaClass.getDeclaredField("dataStore").apply { isAccessible=true }.set(store,memory)
            every { rpc.serializer } returns KotlinXSerializer(Json { ignoreUnknownKeys=true })
            coEvery { rpc.rpc("sync_pull_profiles") } coAnswers {
                calls.incrementAndGet()
                val json=immediate ?: run {
                    val r=Reply();synchronized(replies) { replies.add(r) };requests.send(r);if(nonCooperativeReply) withContext(NonCancellable) { r.result.await() } else r.result.await()
                }
                PostgrestResult(json,Headers.Empty,rpc)
            }
            coEvery { rpc.rpc("sync_push_profiles",any<JsonObject>()) } coAnswers {
                beforeSend();if(offline) throw IOException("offline")
                sent += secondArg<JsonObject>().getValue("p_profiles").jsonArray.map { it.jsonObject.getValue("profile_index").jsonPrimitive.int to it.jsonObject.getValue("name").jsonPrimitive.content }
                PostgrestResult("null",Headers.Empty,rpc)
            }
            coEvery { rpc.rpc("sync_delete_profile_data",any<JsonObject>()) } coAnswers {
                if(offline) throw IOException("offline")
                dataRemoved += secondArg<JsonObject>().getValue("p_profile_id").jsonPrimitive.int
                PostgrestResult("null",Headers.Empty,rpc)
            }
            profiles=mockk<ProfileManager>(relaxed=true) { coEvery { publishRemoteProfiles(any(),any()) } coAnswers { secondArg<suspend ()->Boolean>().invoke() } }
            every { profiles.localListChanges } returns listChanges
            every { profiles.profiles } returns MutableStateFlow(emptyList())
            service=ProfileSyncService(auth,rpc,store,profiles,mockk<SyncClientIdentity>(relaxed=true),mockk(relaxed=true))
        }
        suspend fun seed() { store.replaceAllProfiles(listOf(UserProfile(id=2,name="Fresh current",avatarColorHex="#1E88E5"))) }
        @Suppress("UNCHECKED_CAST")
        fun currentProfiles():List<UserProfile> {
            // Constructor-created public flows capture its original DataStore.
            // Inspect the injected core through the same actual private decoder;
            // never open that unused filesystem delegate in this fixture.
            val decode=store.javaClass.getDeclaredMethod("parseProfiles",String::class.java).apply { isAccessible=true }
            return decode.invoke(store,memory.values.value[stringPreferencesKey("profiles_json")]) as List<UserProfile>
        }
        suspend fun assertFresh() { assertEquals("Fresh current",currentProfiles().single { it.id==2 }.name) }
        fun freshAccount(sameId:Boolean=false) { authState.value=AuthState.FullAccount(if(sameId) "old-account" else "new-account",if(sameId) "old@example.invalid" else "fresh@example.invalid") }
        fun close() { synchronized(replies) { replies.forEach { it.result.complete("[]") } };requests.close() }
    }
    @Before fun start() { mockkStatic(SystemClock::class);every { SystemClock.elapsedRealtime() } returns 10_000L }
    @After fun finish() { unmockkStatic(SystemClock::class) }
    private fun actual(block:suspend CoroutineScope.(Fixture)->Unit)=runBlocking {
        withTimeout(15_000) {
            val f=Fixture();f.seed()
            try { block(f) } finally { if(f.memory.mutex.holdsLock(f)) f.memory.mutex.unlock(f);f.close() }
        }
    }
    @Test fun `ordinary current profile pull decodes and commits remote profile metadata`() = actual { f ->
        val work=async { f.service.pullFromRemote(true) };f.requests.receive().result.complete(REMOTE)
        assertTrue(work.await().isSuccess)
        assertEquals("Old remote",f.currentProfiles().single { it.id==2 }.name)
    }
    @Test fun `empty remote profile list preserves current local profile metadata`() = actual { f ->
        val work=async { f.service.pullFromRemote(true) };f.requests.receive().result.complete("[]")
        assertTrue(work.await().isSuccess);f.assertFresh()
    }
    @Test fun `fresh current profile pull cache suppresses duplicate ordinary RPC`() = actual { f ->
        f.immediate=REMOTE
        assertTrue(f.service.pullFromRemote().isSuccess);assertTrue(f.service.pullFromRemote().isSuccess)
        assertEquals(1,f.calls.get())
    }
    @Test fun `forced current profile pull preserves explicit refresh RPC`() = actual { f ->
        f.immediate=REMOTE
        assertTrue(f.service.pullFromRemote().isSuccess);assertTrue(f.service.pullFromRemote(true).isSuccess)
        assertEquals(2,f.calls.get())
    }
    @Test fun `old remote profile reply cannot replace a different current account`() = actual { f ->
        val old=async { f.service.pullFromRemote(true) };val reply=f.requests.receive()
        f.freshAccount();reply.result.complete(REMOTE);old.await();f.assertFresh()
    }
    @Test fun `old remote profile reply cannot restore metadata after signout`() = actual { f ->
        val old=async { f.service.pullFromRemote(true) };val reply=f.requests.receive()
        f.authState.value=AuthState.SignedOut;reply.result.complete(REMOTE);old.await();f.assertFresh()
    }
    @Test fun `account change while actual profile edit waits cannot commit old metadata`() = actual { f ->
        f.memory.mutex.lock(f);f.memory.entered=CompletableDeferred();f.immediate=REMOTE
        val old=async { f.service.pullFromRemote(true) }
        f.memory.entered!!.await();f.freshAccount()
        f.memory.mutex.unlock(f);old.await();f.assertFresh()
    }
    @Test fun `signed out initial pull does not admit an account profile RPC`() = actual { f ->
        f.authState.value=AuthState.SignedOut;f.immediate=REMOTE
        f.service.pullFromRemote(true);assertEquals(0,f.calls.get());f.assertFresh()
    }
    @Test fun `retired remote pull does not return old profiles as a current successful result`() = actual { f ->
        val old=async { f.service.pullFromRemote(true) };val reply=f.requests.receive()
        f.freshAccount();reply.result.complete(REMOTE)
        assertFalse("retired result must not be accepted as current remote profiles",old.await().getOrNull().orEmpty().any { it.name=="Old remote" })
    }
    @Test fun `ordinary current JWT refresh retry preserves profile metadata synchronization`() = actual { f ->
        coEvery { f.auth.refreshSessionIfJwtExpired(any()) } returns true
        coEvery { f.rpc.rpc("sync_pull_profiles") } coAnswers {
            if(f.calls.incrementAndGet()==1) throw IOException("controlled auth-expired reply")
            PostgrestResult(REMOTE,Headers.Empty,f.rpc)
        }
        assertTrue(f.service.pullFromRemote(true).isSuccess)
        assertEquals(2,f.calls.get());assertEquals("Old remote",f.currentProfiles().single { it.id==2 }.name)
    }
    @Test fun `account change during JWT refresh cannot admit another old profile RPC`() = actual { f ->
        coEvery { f.auth.refreshSessionIfJwtExpired(any()) } coAnswers { f.freshAccount();true }
        coEvery { f.rpc.rpc("sync_pull_profiles") } coAnswers {
            if(f.calls.incrementAndGet()==1) throw IOException("controlled auth-expired reply")
            PostgrestResult(REMOTE,Headers.Empty,f.rpc)
        }
        f.service.pullFromRemote(true);assertEquals(1,f.calls.get());f.assertFresh()
    }
    @Test fun `cancelled caller late noncooperative reply cannot write profile metadata`() = actual { f ->
        f.nonCooperativeReply=true
        val old=async { f.service.pullFromRemote(true) };val reply=f.requests.receive()
        old.cancel();reply.result.complete(REMOTE);old.join();f.assertFresh()
    }
    @Test fun `a refresh in use applies the account list`() = actual { f ->
        f.immediate=REMOTE
        assertTrue(f.service.refreshProfiles { true });assertEquals("Old remote",f.currentProfiles().single { it.id==2 }.name)
    }
    @Test fun `a refresh is not even asked for while it may not apply`() = actual { f ->
        f.immediate=REMOTE
        assertFalse(f.service.refreshProfiles { false });assertEquals(0,f.calls.get());f.assertFresh()
    }
    @Test fun `a film started while the list was on its way keeps the profile, and the next refresh asks again`() = actual { f ->
        var playing=false
        val work=async { f.service.refreshProfiles { !playing } };val reply=f.requests.receive()
        playing=true;reply.result.complete(REMOTE);assertFalse(work.await());f.assertFresh()
        playing=false;f.immediate=REMOTE
        assertTrue(f.service.refreshProfiles { !playing });assertEquals(2,f.calls.get())
    }
    @Test fun `a film started while the list waits to be written keeps the profile`() = actual { f ->
        var playing=false
        f.memory.mutex.lock(f);f.memory.entered=CompletableDeferred();f.immediate=REMOTE
        val work=async { f.service.refreshProfiles { !playing } }
        f.memory.entered!!.await();playing=true;f.memory.mutex.unlock(f)
        assertFalse(work.await());f.assertFresh()
    }
    private fun account(vararg entries:Pair<Int,String>)=entries.joinToString(",","[","]") { (id,name) -> "{\"profile_index\":$id,\"name\":\"$name\",\"avatar_color_hex\":\"#1E88E5\"}" }
    private suspend fun Fixture.known(vararg entries:Pair<Int,String>) { immediate=account(*entries);assertTrue(service.pullFromRemote(true).isSuccess) }
    @Test fun `a new profile whose upload failed is sent at the next start instead of being removed`() = actual { f ->
        f.known(1 to "Main",2 to "Kid")
        f.change(3,"New");f.offline=true;assertTrue(f.service.pushToRemote().isFailure);f.offline=false
        assertTrue(f.service.pullFromRemote().isSuccess)
        assertEquals(mapOf(1 to "Main",2 to "Kid",3 to "New"),f.names())
        assertEquals(listOf(listOf(1 to "Main",2 to "Kid",3 to "New")),f.sent);assertTrue(f.unsent().isEmpty())
    }
    @Test fun `an unsent name goes up, and what other devices changed meanwhile stays`() = actual { f ->
        f.known(1 to "Main",2 to "Kid",3 to "Guest")
        f.change(2,"Kid renamed");f.immediate=account(1 to "Main",2 to "Kid",4 to "Added elsewhere")
        assertTrue(f.service.pullFromRemote().isSuccess)
        val expected=mapOf(1 to "Main",2 to "Kid renamed",4 to "Added elsewhere")
        assertEquals(expected,f.names());assertEquals(expected,f.sent.single().toMap())
    }
    @Test fun `an unsent removal is finished, data first`() = actual { f ->
        f.known(1 to "Main",2 to "Kid");f.remove(2)
        assertTrue(f.service.pullFromRemote().isSuccess)
        assertEquals(listOf(2),f.dataRemoved);assertEquals(listOf(listOf(1 to "Main")),f.sent)
        assertEquals(mapOf(1 to "Main"),f.names());assertTrue(f.unsent().isEmpty())
    }
    @Test fun `a number reused by another device is not touched by an unsent removal`() = actual { f ->
        f.known(1 to "Main",2 to "Kid");f.remove(2);f.immediate=account(1 to "Main",2 to "Somebody new")
        assertTrue(f.service.pullFromRemote().isSuccess)
        assertTrue(f.dataRemoved.isEmpty()&&f.sent.isEmpty());assertEquals("Somebody new",f.names()[2]);assertTrue(f.unsent().isEmpty())
    }
    @Test fun `while the upload is refused the box keeps its own list and tries again`() = actual { f ->
        f.known(1 to "Main",2 to "Kid");f.change(3,"New");f.offline=true
        assertTrue(f.service.pullFromRemote().isSuccess)
        assertEquals("New",f.names()[3]);assertEquals(listOf(3),f.unsent().map { it.id })
        f.offline=false;assertTrue(f.service.pullFromRemote().isSuccess)
        assertEquals("New",f.sent.single().toMap()[3]);assertTrue(f.unsent().isEmpty())
    }
    @Test fun `a second change made while the first is sent goes up as well`() = actual { f ->
        f.known(1 to "Main",2 to "Kid");f.change(2,"First")
        var again=true
        f.beforeSend={ if(again) { again=false;f.change(2,"Second") } }
        assertTrue(f.service.pullFromRemote().isSuccess)
        assertEquals("Second",f.names()[2]);assertEquals("Second",f.sent.last().toMap()[2]);assertTrue(f.unsent().isEmpty())
    }
    @Test fun `a change that went through the ordinary way leaves nothing to send`() = actual { f ->
        f.known(1 to "Main",2 to "Kid");f.change(2,"New name")
        every { f.profiles.profiles } returns MutableStateFlow(f.currentProfiles())
        assertTrue(f.service.pushToRemote().isSuccess);assertTrue(f.unsent().isEmpty())
    }
    @Test fun `a profile changed here while the list was on its way is not undone`() = actual { f ->
        f.known(1 to "Main",2 to "Kid");f.immediate=null
        val work=async { f.service.pullFromRemote(true) };val reply=f.requests.receive()
        f.change(3,"New");reply.result.complete(account(1 to "Main",2 to "Kid"))
        assertTrue(work.await().isSuccess);assertEquals("New",f.names()[3])
    }
    @Test fun `a list replaced after an unsent rename does not delete the profile from the account`() = actual { f ->
        f.known(1 to "Main",2 to "Kid");f.change(2,"Renamed");f.offline=true;f.service.pushToRemote();f.offline=false
        f.store.replaceAllProfiles(listOf(UserProfile(id=1,name="Main",avatarColorHex="#1E88E5")))
        assertTrue(f.service.pullFromRemote(true).isSuccess)
        assertTrue(f.sent.isEmpty()&&f.dataRemoved.isEmpty());assertEquals("Kid",f.names()[2]);assertTrue(f.unsent().isEmpty())
    }
    @Test fun `a list that cannot be read after an unsent rename deletes nothing from the account`() = actual { f ->
        f.known(1 to "Main",2 to "Kid");f.change(2,"Renamed")
        f.memory.updateData { prefs -> prefs.toMutablePreferences().apply { this[stringPreferencesKey("profiles_json")]="[{" } }
        assertTrue(f.service.pullFromRemote(true).isSuccess)
        assertTrue(f.sent.isEmpty()&&f.dataRemoved.isEmpty());assertEquals("Kid",f.names()[2])
    }
    @Test fun `a profile deleted while signed out comes back from the account, its unsent rename does not delete it`() = actual { f ->
        f.known(1 to "Main",2 to "Kid");f.change(2,"Renamed")
        f.authState.value=AuthState.SignedOut;f.lastAccount=null;f.remove(2)
        f.freshAccount(sameId=true);f.lastAccount="old-account"
        assertTrue(f.service.pullFromRemote(true).isSuccess)
        assertTrue(f.sent.isEmpty()&&f.dataRemoved.isEmpty());assertEquals("Kid",f.names()[2])
    }
    @Test fun `a removal not sent before a restart is still finished`() = actual { f ->
        f.known(1 to "Main",2 to "Kid");f.remove(2);f.offline=true;f.service.pullFromRemote(true);f.offline=false
        val saved=f.memory.values.value
        val next=Fixture();next.memory.values.value=saved;next.immediate=account(1 to "Main",2 to "Kid")
        assertTrue(next.service.pullFromRemote().isSuccess)
        assertEquals(listOf(2),next.dataRemoved);assertEquals(listOf(listOf(1 to "Main")),next.sent)
        assertEquals(mapOf(1 to "Main"),next.names());assertTrue(next.unsent().isEmpty());next.close()
    }
    @Test fun `signing out with the box cleared drops the marks`() = actual { f ->
        f.known(1 to "Main",2 to "Kid");f.change(2,"Renamed");assertEquals(1,f.unsent().size)
        f.store.clearAll();assertTrue(f.unsent().isEmpty())
    }
    @Test fun `another account's unsent changes are left alone`() = actual { f ->
        f.known(1 to "Main",2 to "Kid");f.change(3,"New");f.freshAccount();f.immediate=account(1 to "Other main")
        assertTrue(f.service.pullFromRemote().isSuccess)
        assertTrue(f.sent.isEmpty());assertEquals(mapOf(1 to "Other main"),f.names())
    }
    @Test fun `the account's rating limits are back before its profiles show up`() = actual { f ->
        f.immediate=account(1 to "Main",2 to "Kid");var shown=emptyMap<Int,String>()
        every { f.profiles.putLimitsBack(any(),any()) } answers { shown=f.names() }
        assertTrue(f.service.pullFromRemote(true).isSuccess)
        io.mockk.verify(exactly=1) { f.profiles.putLimitsBack("old-account",setOf(1,2)) }
        assertEquals("Fresh current",shown[2]);assertEquals("Kid",f.names()[2])
    }
    @Test fun `an empty or late list puts no rating limits back`() = actual { f ->
        f.immediate="[]";assertTrue(f.service.pullFromRemote(true).isSuccess)
        f.immediate=null;val old=async { f.service.pullFromRemote(true) };val reply=f.requests.receive()
        f.freshAccount();reply.result.complete(REMOTE);old.await()
        io.mockk.verify(exactly=0) { f.profiles.putLimitsBack(any(),any()) }
    }
    companion object { private const val REMOTE="[{\"profile_index\":2,\"name\":\"Old remote\",\"avatar_color_hex\":\"#1E88E5\"}]" }
}
