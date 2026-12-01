package kr.crz.audio

import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttException
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class MqttPublisher(
    private val config: Config,
    private val status: (String) -> Unit,
) : AutoCloseable {
    private val running = AtomicBoolean(true)
    private val pending = ArrayBlockingQueue<Event>(8)
    private val sessionLock = Any()
    private var online = false
    private var dropped = 0L
    private val worker = Thread(::run, "crz-mqtt")

    fun start() = worker.start()

    fun send(event: Event) = synchronized(sessionLock) {
        if (!running.get()) return
        if (!online || !pending.offer(event)) {
            dropped++
            report()
        }
    }

    private fun report() {
        val connection = if (online) "연결" else "오프라인"
        status("MQTT $connection · QoS 0 · 미전송 $dropped")
    }

    private fun changeConnection(connected: Boolean) = synchronized(sessionLock) {
        if (!running.get()) return@synchronized
        if (!connected) {
            while (pending.poll() != null) dropped++
        }
        online = connected
        report()
    }

    private fun run() {
        val id = "crz" + UUID.randomUUID().toString().replace("-", "").take(16)
        val client = MqttClient("tcp://127.0.0.1:${config.brokerPort}", id, MemoryPersistence())
        client.timeToWait = 2500
        val options = MqttConnectOptions().apply {
            mqttVersion = MqttConnectOptions.MQTT_VERSION_3_1_1
            isCleanSession = true
            keepAliveInterval = 60
            connectionTimeout = 2
            isAutomaticReconnect = false
        }
        try {
            while (running.get()) {
                try {
                    client.connect(options)
                    changeConnection(true)
                    while (running.get() && client.isConnected) {
                        val event = pending.poll(500, TimeUnit.MILLISECONDS) ?: continue
                        if (!running.get()) break
                        try {
                            client.publish(config.topic, event.json().toByteArray(Charsets.UTF_8), 0, false)
                        } catch (failure: MqttException) {
                            synchronized(sessionLock) { dropped++ }
                            throw failure
                        }
                    }
                } catch (_: MqttException) {
                    if (client.isConnected) runCatching { client.disconnectForcibly(0, 0, false) }
                } finally {
                    changeConnection(false)
                }
                if (running.get()) Thread.sleep(2000)
            }
        } catch (_: InterruptedException) {
            // Wake promptly on stop. Pending QoS 0 events belong to this run only.
        } finally {
            runCatching { client.disconnectForcibly(0, 200) }
            runCatching { client.close(true) }
        }
    }

    override fun close() {
        synchronized(sessionLock) {
            running.set(false)
            online = false
            pending.clear()
        }
        worker.interrupt()
    }
}
