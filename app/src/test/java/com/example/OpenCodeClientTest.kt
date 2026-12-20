package com.example

import com.example.agent.AgentConfig
import com.example.agent.McpServerConfig
import com.example.data.local.DefaultRepoSeed
import com.example.opencode.DeviceVerificationStatus
import com.example.opencode.OpenCodeApiFlavor
import com.example.opencode.OpenCodeChatAdapter
import com.example.opencode.OpenCodeClient
import com.example.opencode.OpenCodeClientException
import com.example.opencode.OpenCodeEvent
import com.example.opencode.OpenCodePermissionReply
import com.example.opencode.OpenCodePermissionRequest
import com.example.opencode.OpenCodePinnedRelease
import com.example.opencode.OpenCodeProviderMatrix
import com.example.opencode.OpenCodeRuntimeManager
import com.example.opencode.OpenCodeWorkspaceSync
import com.example.opencode.RuntimeMode
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * Protocol contract and Phase 1C.2 verifier tests against an in-process loopback HTTP/SSE stub
 * built from documented OpenCode V2 (v2.3.2) schemas.
 *
 * Note: These tests verify serialization, auth, V2 /interrupt (active + idle), experimental log
 * sequence resynchronization + 404 fallback, cancellation-permission race guard, restart idempotency,
 * secret sanitization, and test-harness mechanics on JVM loopback fixtures. They do NOT constitute
 * physical Android device verification against Termux/Bionic.
 */
class OpenCodeClientTest {

    private lateinit var server: HttpServer
    private var port: Int = 0
    private val lastRequestBody = AtomicReference("")
    private val lastDirectoryHeader = AtomicReference<String?>(null)
    private val lastEventIdSeen = AtomicReference<String?>(null)
    private val sessionCreateCount = AtomicInteger(0)
    private val promptSubmitCount = AtomicInteger(0)
    private val abortRouteCallCount = AtomicInteger(0)
    private val interruptRouteCallCount = AtomicInteger(0)
    private val permissionReplyCount = AtomicInteger(0)

    private val expireNextPermission = AtomicBoolean(false)
    private val simulateV1Compat = AtomicBoolean(false)
    private val returnMalformedJson = AtomicBoolean(false)
    private val sseDropOnFirstConnect = AtomicBoolean(false)
    private val sessionBusyOnNextInterrupt = AtomicBoolean(true)
    private val experimentalLogSupported = AtomicBoolean(true)
    private val autoWriteWorkspaceToken = AtomicBoolean(false)

    private lateinit var tempWorkspaceDir: File

    private val expectedPassword = "test-local-secret"
    private val expectedAuth = "Basic " + Base64.getEncoder().encodeToString("opencode:$expectedPassword".toByteArray())

    @Before
    fun setUp() {
        tempWorkspaceDir = Files.createTempDirectory("archcode_ws_test").toFile()
        server = startStubServer(0)
        port = server.address.port
    }

    @After
    fun tearDown() {
        runCatching { server.stop(0) }
        runCatching { tempWorkspaceDir.deleteRecursively() }
    }

    private fun startStubServer(bindPort: Int): HttpServer {
        val srv = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), bindPort), 0)

        srv.createContext("/doc") { exchange ->
            if (exchange.requestHeaders.getFirst("Authorization") != expectedAuth) {
                exchange.sendResponseHeaders(401, 0)
                exchange.close()
                return@createContext
            }
            val body = if (simulateV1Compat.get()) {
                """{"openapi":"3.1.0","info":{"version":"1.19.6"},"paths":{"/global/health":{},"\/session":{},"\/global\/event":{}}}"""
            } else {
                """{"openapi":"3.1.0","info":{"version":"2.3.2"},"paths":{"/api/info":{},"\/api\/session":{},"\/api\/session\/{sessionID}\/prompt":{},"\/api\/session\/{sessionID}\/interrupt":{},"\/api\/experimental\/session\/{sessionID}\/log":{},"\/api\/session\/{sessionID}\/permission\/{reqId}\/reply":{},"\/api\/event":{},"\/api\/provider":{},"\/api\/model":{},"\/api\/agent":{}}}"""
            }.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        srv.createContext("/api/info") { exchange ->
            if (exchange.requestHeaders.getFirst("Authorization") != expectedAuth) {
                val err = """{"error":"unauthorized","Authorization":"Basic fakeLeakShouldBeSanitized"}""".toByteArray()
                exchange.sendResponseHeaders(401, err.size.toLong())
                exchange.responseBody.use { it.write(err) }
                return@createContext
            }
            if (simulateV1Compat.get()) {
                exchange.sendResponseHeaders(404, 0)
                exchange.close()
                return@createContext
            }
            if (returnMalformedJson.get()) {
                val bad = "{not-valid-json".toByteArray()
                exchange.sendResponseHeaders(200, bad.size.toLong())
                exchange.responseBody.use { it.write(bad) }
                return@createContext
            }
            val ok = """{"data":{"healthy":true,"version":"2.3.2","hostname":"termux-arm64"}}""".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, ok.size.toLong())
            exchange.responseBody.use { it.write(ok) }
        }

        srv.createContext("/global/health") { exchange ->
            val ok = """{"healthy":true,"version":"1.19.6"}""".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, ok.size.toLong())
            exchange.responseBody.use { it.write(ok) }
        }

        srv.createContext("/api/experimental/session") { exchange ->
            if (!experimentalLogSupported.get()) {
                val err = """{"error":"experimental log route not found"}""".toByteArray()
                exchange.sendResponseHeaders(404, err.size.toLong())
                exchange.responseBody.use { it.write(err) }
                return@createContext
            }
            val query = exchange.requestURI.rawQuery.orEmpty()
            val after = query.split('&')
                .firstOrNull { it.startsWith("after=") }
                ?.removePrefix("after=")
                ?.toLongOrNull() ?: 0L

            val allEntries = listOf(
                1L to """{"seq":1,"type":"message.part.updated","properties":{"sessionID":"ses_v2_01","delta":"Recovered delta 1"}}""",
                2L to """{"seq":2,"type":"message.part.updated","properties":{"part":{"sessionID":"ses_v2_01","type":"tool","tool":"write","state":{"status":"completed"}}}}""",
                3L to """{"seq":3,"type":"session.idle","properties":{"sessionID":"ses_v2_01"}}"""
            ).filter { it.first > after }

            val body = """{"data":[${allEntries.joinToString(",") { it.second }}]}""".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        srv.createContext("/api/session") { exchange ->
            lastDirectoryHeader.set(exchange.requestHeaders.getFirst("x-opencode-directory"))
            val bodyText = exchange.requestBody.bufferedReader().readText()
            lastRequestBody.set(bodyText)
            val path = exchange.requestURI.path

            when {
                exchange.requestMethod == "POST" && path == "/api/session" -> {
                    sessionCreateCount.incrementAndGet()
                    val body = """{"data":{"id":"ses_v2_01","title":"Verify V2","directory":"${tempWorkspaceDir.absolutePath}"}}""".toByteArray()
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(200, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                }
                exchange.requestMethod == "GET" && path == "/api/session" -> {
                    val body = """{"data":[{"id":"ses_v2_01","title":"Verify V2","directory":"${tempWorkspaceDir.absolutePath}"}]}""".toByteArray()
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(200, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                }
                exchange.requestMethod == "POST" && path == "/api/session/ses_v2_01/prompt" -> {
                    promptSubmitCount.incrementAndGet()
                    if (autoWriteWorkspaceToken.get()) {
                        val fileMatch = Regex("archcode_verify_(\\d+)\\.txt").find(bodyText)
                        if (fileMatch != null) {
                            val nonce = fileMatch.groupValues[1]
                            File(tempWorkspaceDir, "archcode_verify_$nonce.txt")
                                .writeText("ARCHCODE_VERIFY_$nonce")
                        }
                    }
                    val body = """{"data":{"accepted":true}}""".toByteArray()
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(202, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                }
                exchange.requestMethod == "GET" && path == "/api/session/ses_v2_01/message" -> {
                    val fileMatch = Regex("archcode_verify_(\\d+)\\.txt").find(lastRequestBody.get())
                    val createdFileToken = tempWorkspaceDir.listFiles()
                        ?.firstOrNull { it.name.startsWith("archcode_verify_") }
                        ?.readText()
                        ?: "ARCHCODE_PING_OK"
                    val body = """{"data":[{"info":{"id":"msg_1","role":"user"},"parts":[{"type":"text","text":"Verify task"}]},{"info":{"id":"msg_2","role":"assistant","finish":"stop"},"parts":[{"type":"tool","tool":"write","state":{"status":"completed"}},{"type":"text","text":"Completed task: $createdFileToken"}]}]}""".toByteArray()
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(200, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                }
                exchange.requestMethod == "POST" && path == "/api/session/ses_v2_01/interrupt" -> {
                    interruptRouteCallCount.incrementAndGet()
                    val busy = sessionBusyOnNextInterrupt.get()
                    val body = """{"data":{"interrupted":$busy}}""".toByteArray()
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(200, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                }
                exchange.requestMethod == "POST" && path == "/api/session/ses_v2_01/abort" -> {
                    abortRouteCallCount.incrementAndGet()
                    exchange.sendResponseHeaders(410, 0)
                    exchange.close()
                }
                exchange.requestMethod == "POST" && path.startsWith("/api/session/ses_v2_01/permission/") && path.endsWith("/reply") -> {
                    if (expireNextPermission.get()) {
                        val err = """{"error":"permission request expired"}""".toByteArray()
                        exchange.sendResponseHeaders(410, err.size.toLong())
                        exchange.responseBody.use { it.write(err) }
                    } else {
                        permissionReplyCount.incrementAndGet()
                        val body = """{"data":true}""".toByteArray()
                        exchange.responseHeaders.add("Content-Type", "application/json")
                        exchange.sendResponseHeaders(200, body.size.toLong())
                        exchange.responseBody.use { it.write(body) }
                    }
                }
                else -> {
                    exchange.sendResponseHeaders(404, 0)
                    exchange.close()
                }
            }
        }

        srv.createContext("/api/provider") { exchange ->
            val body = """
                {
                  "data": {
                    "all": [
                      {
                        "id": "openrouter",
                        "name": "OpenRouter",
                        "pricingTier": "mixed",
                        "authRequired": true,
                        "freeTierEligible": false,
                        "toolCallSupported": true,
                        "models": {"qwen/qwen3-coder:free": {}, "anthropic/claude-opus-4": {}}
                      },
                      {
                        "id": "pollinations",
                        "name": "Pollinations",
                        "pricingTier": "free",
                        "authRequired": false,
                        "freeTierEligible": true,
                        "toolCallSupported": false,
                        "models": {"openai-fast": {}}
                      }
                    ],
                    "connected": ["pollinations"]
                  }
                }
            """.trimIndent().toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        srv.createContext("/api/model") { exchange ->
            val body = """
                {
                  "data": [
                    {
                      "id": "qwen/qwen3-coder:free",
                      "providerID": "openrouter",
                      "name": "Qwen3 Coder Free",
                      "cost": {"input": 0, "output": 0},
                      "authRequired": true,
                      "freeTierEligible": false,
                      "capabilities": {"toolcall": true},
                      "limit": {"context": 262144},
                      "available": true
                    },
                    {
                      "id": "openai-fast",
                      "providerID": "pollinations",
                      "name": "OpenAI Fast",
                      "cost": {"input": 0, "output": 0},
                      "authRequired": false,
                      "freeTierEligible": true,
                      "capabilities": {"toolcall": false},
                      "limit": {"context": 32768},
                      "available": true
                    }
                  ]
                }
            """.trimIndent().toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        srv.createContext("/api/agent") { exchange ->
            val body = """
                {
                  "data": [
                    {"id": "build", "name": "Build", "description": "Default coding agent", "mode": "primary"},
                    {"id": "plan", "name": "Plan", "description": "Read-only planner", "mode": "primary"}
                  ]
                }
            """.trimIndent().toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        srv.createContext("/api/event") { exchange ->
            lastEventIdSeen.set(exchange.requestHeaders.getFirst("Last-Event-ID"))
            if (sseDropOnFirstConnect.compareAndSet(true, false)) {
                val partial = "id: ev_1\ndata: {\"data\":{\"type\":\"message.part.updated\",\"properties\":{\"delta\":\"Part 1 \"}}}\n\n".toByteArray()
                exchange.responseHeaders.add("Content-Type", "text/event-stream")
                exchange.sendResponseHeaders(200, partial.size.toLong())
                exchange.responseBody.use { it.write(partial) }
                return@createContext
            }
            val ssePayload = buildString {
                append(": keepalive\n\n")
                append("id: ev_2\n")
                append("data: {\"data\":{\"type\":\"message.part.updated\",\"properties\":{\"delta\":\"Hello from V2\",\"part\":{\"sessionID\":\"ses_v2_01\",\"type\":\"text\",\"text\":\"Hello from V2\"}}}}\n\n")
                append("id: ev_3\n")
                append("data: {\"data\":{\"type\":\"message.part.updated\",\"properties\":{\"part\":{\"sessionID\":\"ses_v2_01\",\"type\":\"tool\",\"tool\":\"write\",\"state\":{\"status\":\"completed\"}}}}}\n\n")
                append("id: ev_4\n")
                append("data: {\"data\":{\"type\":\"permission.asked\",\"properties\":{\"id\":\"perm_99\",\"sessionID\":\"ses_v2_01\",\"permission\":\"shell\",\"patterns\":[\"ls -la\"]}}}\n\n")
            }.toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, ssePayload.size.toLong())
            exchange.responseBody.use { it.write(ssePayload) }
        }

        srv.start()
        return srv
    }

    @Test
    fun runtimeDiscoveryAndAuthEnforceV2ContractAndFallbackCompat() = runBlocking {
        val unauthClient = OpenCodeClient(baseUrlProvider = { "http://127.0.0.1:$port" })
        val unauthRes = unauthClient.discoverContract()
        assertTrue(unauthRes.isFailure)
        assertTrue(unauthRes.exceptionOrNull() is OpenCodeClientException.Unauthorized)

        val authClient = OpenCodeClient(
            baseUrlProvider = { "http://127.0.0.1:$port" },
            passwordProvider = { expectedPassword }
        )
        val report = authClient.discoverContract().getOrThrow()
        assertEquals(OpenCodeApiFlavor.V2_API_PREFIX, report.flavor)
        assertEquals("2.3.2", report.reportedServerVersion)
        assertEquals("2.3.2", report.openApiSpecVersion)
        assertTrue(report.dataWrappedResponses)
        assertTrue(report.supportsApiInfo)
        assertTrue(report.supportsApiSession)
        assertTrue(report.supportsInterrupt)
        assertTrue(report.supportsExperimentalSessionLog)
        assertTrue(report.supportsProviderDiscovery)

        simulateV1Compat.set(true)
        val compatReport = authClient.discoverContract().getOrThrow()
        assertEquals(OpenCodeApiFlavor.V1_COMPAT_PREFIX, compatReport.flavor)
        assertEquals("1.19.6", compatReport.reportedServerVersion)
        assertTrue(compatReport.supportsGlobalHealth)
    }

    @Test
    fun sessionLifecyclePromptInterruptIdleAndPermissionFlowsWorkAgainstV2() = runBlocking {
        val client = OpenCodeClient(
            baseUrlProvider = { "http://127.0.0.1:$port" },
            passwordProvider = { expectedPassword }
        )

        val (ses, sesReceipt) = client.createSessionWithReceipt(
            title = "Verify V2",
            directory = tempWorkspaceDir.absolutePath
        ).getOrThrow()
        assertEquals("ses_v2_01", ses.id)
        assertEquals(200, sesReceipt.httpStatus)
        assertEquals("POST /api/session", sesReceipt.route)
        assertTrue(lastRequestBody.get().contains("\"location\":{\"directory\":\"${tempWorkspaceDir.absolutePath}\"}"))
        assertEquals(tempWorkspaceDir.absolutePath, lastDirectoryHeader.get())

        // Admission -> Completion/Messages as distinct operations
        val admitReceipt = client.sendPromptAsyncWithReceipt(
            sessionId = ses.id,
            text = "Create hello.txt",
            providerId = "openrouter",
            modelId = "qwen/qwen3-coder:free",
            agent = "build"
        ).getOrThrow()
        assertEquals(202, admitReceipt.httpStatus)
        assertEquals("POST /api/session/ses_v2_01/prompt", admitReceipt.route)

        val (msgs, msgReceipt) = client.listMessagesWithReceipt(ses.id).getOrThrow()
        assertEquals(200, msgReceipt.httpStatus)
        assertEquals(2, msgs.size)
        assertEquals(listOf("write"), msgs[1].toolCalls)

        // Permissions: approval, rejection, expired (410)
        assertTrue(client.replyPermission(ses.id, "perm_99", OpenCodePermissionReply.ONCE).getOrThrow())
        assertTrue(client.replyPermission(ses.id, "perm_99", OpenCodePermissionReply.REJECT).getOrThrow())
        expireNextPermission.set(true)
        val expiredRes = client.replyPermission(ses.id, "perm_99", OpenCodePermissionReply.ONCE)
        assertTrue(expiredRes.isFailure)
        assertTrue(expiredRes.exceptionOrNull() is OpenCodeClientException.PermissionExpired)

        // V2 interrupt endpoint (active then idle), and verify /abort is NEVER called
        sessionBusyOnNextInterrupt.set(true)
        val activeInterrupt = client.interruptSession(ses.id).getOrThrow()
        assertTrue(activeInterrupt.interrupted)
        assertFalse(activeInterrupt.wasIdle)
        assertEquals("POST /api/session/ses_v2_01/interrupt", activeInterrupt.routeUsed)

        sessionBusyOnNextInterrupt.set(false)
        val idleInterrupt = client.interruptSession(ses.id).getOrThrow()
        assertFalse(idleInterrupt.interrupted)
        assertTrue(idleInterrupt.wasIdle)
        assertEquals(200, idleInterrupt.httpStatus)
        assertEquals(0, abortRouteCallCount.get())
        assertEquals(2, interruptRouteCallCount.get())
    }

    @Test
    fun experimentalLogSequenceRecoveryDeduplicatesAndHandlesUnsupported404() = runBlocking {
        val manager = OpenCodeRuntimeManager(context = null, initialBaseUrl = "http://127.0.0.1:$port")
        manager.setServerPassword(expectedPassword)

        // 1. Sequence-based recovery retrieves entries 1..3 cleanly without duplicating events on repeat sync
        val page1 = manager.client.fetchSessionLog("ses_v2_01", afterSeq = 0L).getOrThrow()
        assertTrue(page1.supported)
        assertEquals(3, page1.entries.size)
        assertEquals(3L, page1.lastSeq)

        val deltaAfterSeq2 = manager.client.fetchSessionLog("ses_v2_01", afterSeq = 2L).getOrThrow()
        assertEquals(1, deltaAfterSeq2.entries.size)
        assertEquals(3L, deltaAfterSeq2.entries[0].seq)

        val appliedFirst = manager.resyncSessionStateAfterDisconnect("ses_v2_01").getOrThrow()
        assertEquals(3, appliedFirst)
        assertEquals(3L, manager.state.value.lastLogSequence)
        assertEquals(true, manager.state.value.supportsExperimentalLog)

        val appliedSecond = manager.resyncSessionStateAfterDisconnect("ses_v2_01").getOrThrow()
        assertEquals(0, appliedSecond)

        // 2. When pinned runtime returns 404 for experimental log, manager degrades honestly without failing
        experimentalLogSupported.set(false)
        val unsupportedPage = manager.client.fetchSessionLog("ses_v2_01", afterSeq = 0L).getOrThrow()
        assertFalse(unsupportedPage.supported)
        assertEquals(404, unsupportedPage.httpStatus)
        manager.resyncSessionStateAfterDisconnect("ses_v2_01").getOrThrow()
        assertEquals(false, manager.state.value.supportsExperimentalLog)
    }

    @Test
    fun sseStreamingAndLastEventIdReconnectionWorkCleanly() = runBlocking {
        val client = OpenCodeClient(
            baseUrlProvider = { "http://127.0.0.1:$port" },
            passwordProvider = { expectedPassword }
        )

        sseDropOnFirstConnect.set(true)
        val firstBatch = client.subscribeEvents().toList()
        assertEquals(1, firstBatch.size)
        assertEquals("ev_1", firstBatch[0].eventId)

        val reconnectBatch = client.subscribeEvents(lastEventId = firstBatch[0].eventId).take(3).toList()
        assertEquals("ev_1", lastEventIdSeen.get())
        assertEquals("Hello from V2", reconnectBatch[0].textDelta)
        assertEquals("write", reconnectBatch[1].toolName)
        assertEquals("perm_99", reconnectBatch[2].permissionRequest?.requestId)
    }

    @Test
    fun providerPreservationMatrixAndSanitizationNeverLeakSecrets() = runBlocking {
        val client = OpenCodeClient(
            baseUrlProvider = { "http://127.0.0.1:$port" },
            passwordProvider = { expectedPassword }
        )

        val providers = client.listProviders().getOrThrow()
        val matrix = OpenCodeProviderMatrix.buildMigrationMatrix(emptyList(), providers)
        assertTrue(matrix.any { it.id == "sandbox_gemini" && it.zeroKeyPreserved })
        assertTrue(matrix.any { it.id == "pollinations" && it.zeroKeyPreserved })
        assertTrue(matrix.any { it.id == "openrouter" && !it.zeroKeyPreserved && it.openCodeConfigCompatible })
        assertTrue(matrix.any { it.id == "opencode_zen" && it.mappedOpenCodeId == "opencode" && it.openCodeConfigCompatible })
        assertTrue(matrix.any { it.id == "nvidia_nim" && it.openCodeConfigCompatible })
        assertTrue(matrix.any { it.id == "groq" && it.openCodeConfigCompatible })

        val sanitizedConfig = OpenCodeProviderMatrix.buildSanitizedOpenCodeConfig(emptyList())
        assertTrue(sanitizedConfig.contains("@ai-sdk/openai-compatible"))
        assertTrue(sanitizedConfig.contains("{env:OPENROUTER_API_KEY}"))
        assertTrue(sanitizedConfig.contains("{env:OPENCODE_API_KEY}"))
        assertTrue(sanitizedConfig.contains("\"apiKey\": \"zero-key\""))
        assertFalse(sanitizedConfig.contains("nvapi-"))
        assertFalse(sanitizedConfig.contains("oc_sk_"))

        val redacted = OpenCodeClient.sanitizeResponseText(
            """{"Authorization":"Basic dXNlcjpzZWNyZXQ=","apiKey":"nvapi-supersecret123","zen":"oc_sk_secret987654","password":"my-pw","note":"Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig"}"""
        )
        assertFalse(redacted.contains("nvapi-supersecret123"))
        assertFalse(redacted.contains("oc_sk_secret987654"))
        assertFalse(redacted.contains("my-pw"))
        assertFalse(redacted.contains("dXNlcjpzZWNyZXQ"))
        assertFalse(redacted.contains("eyJhbGciOiJIUzI1NiJ9"))
    }

    @Test
    fun serverRestartIdempotencyNetworkDropAndCancellationRaceGuardWork() = runBlocking {
        val manager = OpenCodeRuntimeManager(context = null, initialBaseUrl = "http://127.0.0.1:$port")
        manager.setServerPassword(expectedPassword)

        // Create initial session and verify restart reattach creates ZERO duplicate sessions/prompts
        val ses = manager.createVerificationSessionSuspend(title = "Idempotency", directory = tempWorkspaceDir.absolutePath).getOrThrow()
        assertEquals(1, sessionCreateCount.get())
        manager.sendVerificationPromptSuspend(ses.id, "Single prompt").getOrThrow()
        assertEquals(1, promptSubmitCount.get())

        server.stop(0)
        assertTrue(manager.client.health().exceptionOrNull() is OpenCodeClientException.RuntimeNotReachable)
        server = startStubServer(port)

        val reattach = manager.reattachAfterRestartSuspend(ses.id).getOrThrow()
        assertTrue(reattach.contains("0 created") || reattach.contains("0 duplicate"))
        assertEquals(1, sessionCreateCount.get())
        assertEquals(1, promptSubmitCount.get())

        // Cancel race guard blocks late permission from both SSE and direct resolution
        val interruptRes = manager.interruptSessionSuspend(ses.id).getOrThrow()
        assertTrue(interruptRes.interrupted)
        val lateReq = OpenCodePermissionRequest(
            requestId = "perm_99",
            sessionId = ses.id,
            permission = "shell",
            patterns = listOf("rm -rf /tmp/ws"),
            summary = "shell (rm -rf /tmp/ws)"
        )
        manager.handleIncomingEvent(
            OpenCodeEvent(
                eventType = "permission.asked",
                sessionId = ses.id,
                permissionRequest = lateReq
            )
        )
        assertNull(manager.state.value.pendingPermission)
        val raceRes = manager.resolvePermissionSuspend(lateReq, OpenCodePermissionReply.ONCE)
        assertTrue(raceRes.isFailure)
        assertEquals(0, permissionReplyCount.get())

        // Raw socket interruption test
        val dropSocket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val dropPort = dropSocket.localPort
        val acceptThread = thread(start = true) {
            runCatching {
                dropSocket.accept().use { sock ->
                    sock.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-".toByteArray())
                    sock.getOutputStream().flush()
                }
            }
            runCatching { dropSocket.close() }
        }
        val interruptClient = OpenCodeClient(baseUrlProvider = { "http://127.0.0.1:$dropPort" })
        val dropRes = interruptClient.health()
        acceptThread.join(2000)
        assertTrue(dropRes.isFailure)
        assertTrue(OpenCodeClient.isLoopbackUrl("http://127.0.0.1:4096"))
        assertEquals(RuntimeMode.LEGACY_ARCHCODE, RuntimeMode.fromId("unknown"))
        assertEquals("2.3.2", OpenCodePinnedRelease.OPENCODE_VERSION)
    }

    @Test
    fun verificationSuiteRunnerExecutesAllEightTestsAgainstLoopbackFixtures() = runBlocking {
        autoWriteWorkspaceToken.set(true)
        sessionBusyOnNextInterrupt.set(false)
        val manager = OpenCodeRuntimeManager(context = null, initialBaseUrl = "http://127.0.0.1:$port")
        manager.setServerPassword(expectedPassword)
        // Point workspace path to JUnit temp workspace for offline suite runner check
        manager.createVerificationSessionSuspend("Harness Init", tempWorkspaceDir.absolutePath).getOrThrow()

        manager.runAllDeviceVerificationTestsSuspend()
        val tests = manager.state.value.deviceTests
        assertEquals(8, tests.size)
        // T1, T3, T5, T6, T7, T8 all pass cleanly on loopback; T2/T4 probe /storage/emulated/0 on Linux JVM
        val t1 = tests.first { it.id == "t1_runtime_auth" }
        val t3 = tests.first { it.id == "t3_prompt_lifecycle" }
        val t5 = tests.first { it.id == "t5_event_recovery" }
        val t6 = tests.first { it.id == "t6_interrupt_guard" }
        val t7 = tests.first { it.id == "t7_restart_idempotency" }
        val t8 = tests.first { it.id == "t8_providers_matrix" }
        assertEquals(DeviceVerificationStatus.PASS, t1.status)
        assertEquals("2.3.2", t1.runtimeVersion)
        assertEquals(DeviceVerificationStatus.PASS, t3.status)
        assertEquals(DeviceVerificationStatus.PASS, t5.status)
        assertEquals(DeviceVerificationStatus.PASS, t6.status)
        assertEquals(DeviceVerificationStatus.PASS, t7.status)
        assertEquals(DeviceVerificationStatus.PASS, t8.status)
    }

    @Test
    fun workspaceSyncGeneratesSecretFreeOpenCodeConfigAndAgentsMd() {
        val providersWithSecrets = DefaultRepoSeed.defaultProviders().map { p ->
            when (p.id) {
                "nvidia_nim" -> p.copy(apiKey = "nvapi-SUPERSECRETKEY12345")
                "openrouter" -> p.copy(apiKey = "sk-or-v1-SECRET999")
                "opencode_zen" -> p.copy(apiKey = "oc_sk_TESTSECRET999")
                else -> p
            }
        }
        val agentConfig = AgentConfig(
            systemInstructions = "Build interactive apps cleanly.",
            mcpServers = AgentConfig().mcpServers + McpServerConfig(
                id = "custom_docs",
                name = "Docs MCP",
                sourceRepo = "Remote",
                url = "https://mcp.example.com/sse",
                description = "Docs endpoint",
                isBuiltIn = false,
                isEnabled = true
            )
        )

        val json = OpenCodeWorkspaceSync.buildWorkspaceOpenCodeConfig(
            providers = providersWithSecrets,
            agentConfig = agentConfig,
            proxyPort = 8082
        )
        assertTrue(json.contains("\"archcode-proxy\""))
        assertTrue(json.contains("http://127.0.0.1:8082/v1/llm"))
        assertTrue(json.contains("sandbox_gemini/gemini-4-hydrogen"))
        assertTrue(json.contains("pollinations/openai-fast"))
        assertTrue(json.contains("opencode_zen/"))
        assertTrue(json.contains("https://opencode.ai/zen/v1"))
        assertTrue(json.contains("{env:OPENCODE_API_KEY}"))
        assertTrue(json.contains("nvidia_nim/"))
        assertTrue(json.contains("https://mcp.example.com/sse"))
        assertFalse(json.contains("nvapi-SUPERSECRETKEY12345"))
        assertFalse(json.contains("sk-or-v1-SECRET999"))
        assertFalse(json.contains("oc_sk_TESTSECRET999"))

        val agentsMd = OpenCodeWorkspaceSync.buildAgentsMd(agentConfig, 8082)
        assertTrue(agentsMd.contains("http://127.0.0.1:8082/preview/"))
        assertTrue(agentsMd.contains("Build interactive apps cleanly."))

        val syncResult = runBlocking {
            OpenCodeWorkspaceSync.syncToSharedWorkspace(
                sharedPath = tempWorkspaceDir.absolutePath,
                safController = null,
                providers = providersWithSecrets,
                agentConfig = agentConfig,
                proxyPort = 8082
            )
        }
        assertTrue(syncResult.ok)
        assertTrue(File(tempWorkspaceDir, "opencode.json").exists())
        assertTrue(File(tempWorkspaceDir, "AGENTS.md").exists())
    }

    @Test
    fun chatAdapterRoutesTurnsReusesSessionsStreamsDeltasAndInterrupts() = runBlocking {
        val manager = OpenCodeRuntimeManager(context = null, initialBaseUrl = "http://127.0.0.1:$port")
        manager.setServerPassword(expectedPassword)
        val adapter = OpenCodeChatAdapter(manager)

        val mappedGemini = adapter.mapModelRef("sandbox_gemini", "gemini-4-hydrogen", emptyList())
        assertEquals("archcode-proxy", mappedGemini.providerID)
        assertEquals("sandbox_gemini/gemini-4-hydrogen", mappedGemini.modelID)

        val mappedNim = adapter.mapModelRef("nvidia_nim", "meta/llama-3.1-70b-instruct", emptyList())
        assertEquals("archcode-proxy", mappedNim.providerID)
        assertEquals("nvidia_nim/meta/llama-3.1-70b-instruct", mappedNim.modelID)

        val textDeltas = StringBuilder()
        val thinkingDeltas = StringBuilder()
        val errors = mutableListOf<String>()

        val turn1 = adapter.executeChatTurn(
            archCodeSessionId = "arch_sess_1",
            sessionTitle = "Chat Turn 1",
            promptText = "Create hello.txt",
            providerId = "sandbox_gemini",
            modelId = "gemini-4-hydrogen",
            directory = tempWorkspaceDir.absolutePath,
            onTextDelta = { textDeltas.append(it) },
            onThinkingDelta = { thinkingDeltas.append(it) },
            onError = { errors.add(it) }
        )
        assertEquals("ses_v2_01", turn1.openCodeSessionId)
        assertNull(turn1.errorMessage)
        assertTrue(turn1.assistantText.contains("Completed task"))
        assertTrue(turn1.toolCalls.contains("write"))
        assertTrue(textDeltas.toString().contains("Hello from V2"))
        assertTrue(thinkingDeltas.toString().contains("[tool:write]"))
        assertEquals(1, sessionCreateCount.get())
        assertEquals(1, promptSubmitCount.get())

        // Second turn in the same ArchCode session must reuse the existing OpenCode session
        val turn2 = adapter.executeChatTurn(
            archCodeSessionId = "arch_sess_1",
            sessionTitle = "Chat Turn 2",
            promptText = "Read hello.txt",
            providerId = "pollinations",
            modelId = "openai-fast",
            directory = tempWorkspaceDir.absolutePath,
            onTextDelta = {},
            onThinkingDelta = {},
            onError = { errors.add(it) }
        )
        assertEquals("ses_v2_01", turn2.openCodeSessionId)
        assertEquals(1, sessionCreateCount.get())
        assertEquals(2, promptSubmitCount.get())

        sessionBusyOnNextInterrupt.set(true)
        val intRes = adapter.interruptActiveTurn("arch_sess_1").getOrThrow()
        assertTrue(intRes.interrupted)
        assertEquals("POST /api/session/ses_v2_01/interrupt", intRes.routeUsed)
        assertEquals(0, abortRouteCallCount.get())
    }
}
