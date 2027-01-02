// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.protocol).
//
// Finding a host.
package dev.ytmsd.protocol

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One host's answer, and where it came from. */
data class HostAnswer(val hostIp: String, val port: Int, val reply: JsonObject)

/** One desktop's answer to "show your codes", and the address it answered from. */
data class QrAnswer(val hostIp: String, val chainCount: Int)


object Lan {

    /**
     * Ask one address on one port "are you a yt-msd, and what do you host there?".
     * Nothing at all is the answer for a closed port, a port answering with something that is not
     * JSON, and a port that says nothing - and those are the common case on a network of any size.
     */
    fun probeHost(hostIp: String, port: Int, syncCode: String = "", protocolVersion: Int? = null,
                  timeoutMs: Int = Protocol.SCAN_CONNECT_TIMEOUT_MS + Protocol.SCAN_READ_TIMEOUT_MS): JsonObject? {
        var socket: Socket? = null
        try {
            socket = Socket()
            socket.connect(InetSocketAddress(hostIp, port), Protocol.SCAN_CONNECT_TIMEOUT_MS)
            socket.soTimeout = timeoutMs
            Frames.write(socket.getOutputStream(), buildJsonObject {
                put("cmd", Protocol.CMD_HELLO)
                if (syncCode.isNotEmpty()) put("sync_code", syncCode)
                if (protocolVersion != null) put(Protocol.VERSION_KEY, protocolVersion)
            })
            return Frames.read(socket.getInputStream())
        } catch (_: Exception) {
            return null
        } finally {
            try {
                socket?.close()
            } catch (_: Exception) {
                // A socket that will not close is a socket that is not ours to keep.
            }
        }
    }

    /** Ask a list of addresses on a list of ports for their `HELLO` answers, in port order. */
    fun scanForHosts(targets: List<String>, ports: List<Int>, syncCode: String = "",
                     maxWorkers: Int = Protocol.SCAN_MAX_CONCURRENCY,
                     budgetMs: Long = Protocol.SCAN_BUDGET_MS,
                     onReply: ((HostAnswer) -> Unit)? = null,
                     stopAfter: ((HostAnswer) -> Boolean)? = null): List<HostAnswer> {
        val bounded = targets.take(Protocol.SCAN_MAX_TARGETS)
        val pairs = ports.sorted().flatMap { port -> bounded.map { it to port } }
        val found = mutableListOf<HostAnswer>()
        if (pairs.isEmpty()) return found
        val pool = Executors.newFixedThreadPool(maxOf(1, minOf(maxWorkers, pairs.size)))
        val started = System.nanoTime()
        // How many probes the first port's sweep is. The pairs are laid out port-major, so this many of
        // them is the whole network asked once, on the port a host takes unless something else had
        // already taken it - the one question worth asking before the other twenty are asked at all.
        val firstSweep = minOf(bounded.size, pairs.size)
        var stoppedEarly = false
        try {
            val futures = pairs.map { (target, port) ->
                pool.submit(Callable { probeHost(target, port, syncCode) to (target to port) })
            }
            futures.forEachIndexed { index, future ->
                // The answers after the sweep that ended the search are not waited for, and the probes
                // still running are cancelled below rather than left to finish on a pool this scan is
                // leaving.
                if (stoppedEarly) return@forEachIndexed
                val remaining = budgetMs - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
                if (remaining <= 0) return@forEachIndexed
                val (answer, pair) = try {
                    future.get(remaining, TimeUnit.MILLISECONDS)
                } catch (_: Exception) {
                    null to ("" to 0)
                }
                if (answer != null) {
                    val record = HostAnswer(pair.first, pair.second, answer)
                    found.add(record)
                    onReply?.invoke(record)
                }
                // The first port has been asked across the whole network, and one of the answers is the
                // chain being looked for. The other twenty ports exist for a host whose 63350 was taken
                // by something else, which is not the machine a person pressed Scan to find.
                if (stopAfter != null && index + 1 == firstSweep && found.any(stopAfter)) stoppedEarly = true
            }
            futures.forEach { it.cancel(true) }
        } finally {
            pool.shutdownNow()
        }
        return found
    }

    /** The addresses this machine can be reached on, which is where a phone's search starts. */
    fun localAddresses(): List<String> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { nic -> nic.inetAddresses.toList().filterIsInstance<Inet4Address>() }
            .mapNotNull { it.hostAddress }
    } catch (_: Exception) {
        emptyList()
    }

    /** The /24s a phone is allowed to search: the networks it is on, 254 hosts each, under one budget. */
    fun candidateTargets(maxNetworks: Int = Protocol.SCAN_MAX_NETWORKS): List<String> =
        localAddresses().take(maxNetworks).filter { it.count { c -> c == '.' } == 3 }
            .map { it.substringBeforeLast('.') }
            .flatMap { prefix -> (1..254).map { "$prefix.$it" } }
            .take(Protocol.SCAN_MAX_TARGETS)

    /** The addresses a broadcast goes to: the whole network, and each network this machine is on. */
    fun broadcastAddresses(maxNetworks: Int = Protocol.SCAN_MAX_NETWORKS): List<String> =
        (listOf(Protocol.BROADCAST_ALL) + localAddresses().take(maxNetworks)
            .filter { it.count { c -> c == '.' } == 3 }
            .map { it.substringBeforeLast('.') + ".255" }).distinct()

    /**
     * Ask the network to show its codes, and listen for the machines that answer.
     *
     * The ask goes out on the desktop's beacon port every [periodMs] until something answers or
     * [timeoutMs] has gone by. It is repeated because a desktop that had been minimized to the taskbar's
     * icon answers the second ask and not the first: the first is what wakes it, and it answers from a
     * window that was not yet there.
     *
     * The answer is a count and nothing else - the address, the port and the codes themselves are carried
     * by the code the desktop then shows, which is the only way two desktops on one network can be told
     * apart by the phone that read one of their codes.
     */
    fun askForQrCodes(
        timeoutMs: Long = Protocol.QR_DISCOVERY_REQUEST_TIMEOUT_MS,
        periodMs: Long = Protocol.QR_DISCOVERY_REPEAT_MS,
        port: Int = Protocol.UDP_BEACON_PORT,
        targets: List<String> = broadcastAddresses(),
        onAnswer: ((QrAnswer) -> Unit)? = null,
    ): List<QrAnswer> {
        val answers = mutableListOf<QrAnswer>()
        if (targets.isEmpty() || timeoutMs <= 0) return answers
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply {
                broadcast = true
                soTimeout = minOf(periodMs, timeoutMs).toInt().coerceAtLeast(1)
            }
            val question = buildJsonObject { put("type", Protocol.TYPE_QR_REQUEST) }.toString()
                .toByteArray(Charsets.UTF_8)
            val started = System.nanoTime()
            fun elapsedMs(): Long = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            var nextAskAt = 0L
            while (elapsedMs() < timeoutMs && answers.isEmpty()) {
                if (elapsedMs() >= nextAskAt) {
                    nextAskAt += periodMs
                    targets.forEach { target ->
                        try {
                            socket.send(DatagramPacket(question, question.size, InetSocketAddress(target, port)))
                        } catch (_: Exception) {
                            // A network this machine cannot broadcast on is a network to keep trying.
                        }
                    }
                }
                val buffer = ByteArray(1024)
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: Exception) {
                    continue // A period of quiet is the common case on a network, and not a fault.
                }
                val frame = try {
                    PhoneJson.parseToJsonElement(String(packet.data, 0, packet.length, Charsets.UTF_8)) as? JsonObject
                } catch (_: Exception) {
                    null
                } ?: continue
                if (FrameRead.type(frame) != Protocol.TYPE_QR_REPLY) continue
                val answer = QrAnswer(
                    hostIp = packet.address?.hostAddress ?: "",
                    chainCount = FrameRead.int(frame, Protocol.QR_CHAIN_COUNT_KEY),
                )
                if (answers.none { it.hostIp == answer.hostIp }) {
                    answers.add(answer)
                    onAnswer?.invoke(answer)
                }
            }
        } catch (_: Exception) {
            // A socket that cannot be opened at all is a phone that is not on a network a desktop is on.
        } finally {
            try {
                socket?.close()
            } catch (_: Exception) {
                // A socket that will not close is a socket that is not ours to keep.
            }
        }
        return answers
    }

    /** What this machine calls itself, which is what the host writes on its card. */

    fun localIp(): String = try {
        InetAddress.getLocalHost().hostAddress
    } catch (_: Exception) {
        localAddresses().firstOrNull() ?: "0.0.0.0"
    }
}
