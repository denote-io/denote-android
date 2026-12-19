package dev.mbianchi.denote.bridge

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Sends one method call to the Rust bridge and returns its JSON envelope. */
fun interface BridgeTransport {
    fun call(method: String, args: String): String
}

/**
 * [DenoteBridge] over the JSON envelope protocol of `bridge/src/lib.rs`:
 * `{"ok": value}` or `{"error": {"kind", "message"}}`.
 */
class JsonDenoteBridge(
    private val transport: BridgeTransport,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : DenoteBridge {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        classDiscriminator = "kind"
    }

    private suspend fun raw(method: String, args: JsonObject): JsonElement = withContext(dispatcher) {
        val envelope = json.parseToJsonElement(transport.call(method, args.toString())).jsonObject
        envelope["error"]?.jsonObject?.let { error ->
            throw BridgeException(
                kind = error["kind"]?.jsonPrimitive?.content ?: "state",
                message = error["message"]?.jsonPrimitive?.content ?: "The operation failed",
            )
        }
        envelope["ok"] ?: throw BridgeException("state", "The native bridge returned no result")
    }

    private suspend fun <T> call(
        method: String,
        result: KSerializer<T>,
        args: JsonObjectBuilder.() -> Unit = {},
    ): T = json.decodeFromJsonElement(result, raw(method, buildJsonObject(args)))

    private suspend fun run(method: String, args: JsonObjectBuilder.() -> Unit = {}) {
        raw(method, buildJsonObject(args))
    }

    private suspend fun status(method: String, args: JsonObjectBuilder.() -> Unit = {}) =
        call(method, SyncStatus.serializer(), args)

    private suspend fun mapVault(action: String, key: String, value: String) =
        status("sync.mapVault") {
            put("action", action)
            put(key, value)
        }

    /** Opens the core. Call once before anything else. */
    suspend fun initialize(dataDir: String, vaultsDir: String, secretKey: String, appVersion: String) =
        run("init") {
            put("dataDir", dataDir)
            put("vaultsDir", vaultsDir)
            put("secretKey", secretKey)
            put("appVersion", appVersion)
        }

    override suspend fun events() = call("events", EventCounters.serializer())

    override suspend fun vaults() = call("vaults.list", ListSerializer(VaultInfo.serializer()))

    override suspend fun createVault(name: String) =
        call("vaults.create", VaultInfo.serializer()) { put("name", name) }

    override suspend fun entries(vault: String) =
        call("files.list", ListSerializer(Entry.serializer())) { put("vault", vault) }

    override suspend fun read(vault: String, path: String) =
        call("files.read", Note.serializer()) {
            put("vault", vault)
            put("path", path)
        }

    override suspend fun write(vault: String, path: String, content: String, expectedRevision: String?) =
        call("files.write", Note.serializer()) {
            put("vault", vault)
            put("path", path)
            put("content", content)
            put("expectedRevision", expectedRevision)
        }

    override suspend fun createNote(vault: String, path: String, content: String) =
        call("files.create", Note.serializer()) {
            put("vault", vault)
            put("path", path)
            put("content", content)
        }

    override suspend fun createFolder(vault: String, path: String) =
        run("files.createFolder") {
            put("vault", vault)
            put("path", path)
        }

    override suspend fun rename(vault: String, from: String, to: String) =
        run("files.rename") {
            put("vault", vault)
            put("from", from)
            put("to", to)
        }

    override suspend fun trash(vault: String, path: String) =
        run("files.trash") {
            put("vault", vault)
            put("path", path)
        }

    override suspend fun search(vault: String, query: String) =
        call("files.search", ListSerializer(SearchHit.serializer())) {
            put("vault", vault)
            put("query", query)
        }

    override suspend fun appendDaily(vault: String, date: String, text: String) =
        call("files.appendDaily", Note.serializer()) {
            put("vault", vault)
            put("date", date)
            put("text", text)
        }

    override suspend fun syncStatus() = status("sync.status")

    override suspend fun syncConfigure(request: SyncSetupRequest) = json.decodeFromJsonElement(
        SyncStatus.serializer(),
        raw("sync.configure", json.encodeToJsonElement(SyncSetupRequest.serializer(), request).jsonObject),
    )

    override suspend fun syncPair(code: String, deviceName: String) =
        status("sync.pair") {
            put("code", code)
            put("deviceName", deviceName)
        }

    override suspend fun syncUnlock(passphrase: String, remember: Boolean) =
        status("sync.unlock") {
            put("passphrase", passphrase)
            put("remember", remember)
        }

    override suspend fun syncRun() = status("sync.run")

    override suspend fun syncCancel() = run("sync.cancel")

    override suspend fun syncSetOptions(options: SyncOptions) = json.decodeFromJsonElement(
        SyncStatus.serializer(),
        raw("sync.setOptions", json.encodeToJsonElement(SyncOptions.serializer(), options).jsonObject),
    )

    override suspend fun syncEnrollVault(scopeId: String) = mapVault("enroll", "scopeId", scopeId)

    override suspend fun syncDownloadVault(syncId: String, name: String) =
        status("sync.downloadVault") {
            put("syncId", syncId)
            put("name", name)
        }

    override suspend fun syncStopVault(syncId: String) = mapVault("stop", "syncId", syncId)

    override suspend fun syncConfirmDeletions(syncId: String) =
        mapVault("confirm-deletions", "syncId", syncId)

    override suspend fun syncResolve(conflictId: String, choice: ConflictChoice) =
        status("sync.resolve") {
            put("conflictId", conflictId)
            put("choice", choice.wire)
        }

    override suspend fun syncDisconnect() = status("sync.disconnect")
}
