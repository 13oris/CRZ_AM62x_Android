package kr.crz.audio

import android.content.Context
import android.util.Log
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.File
import java.io.InputStream
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest

const val LOG_TAG = "CrzAudio"
private const val FLOAT_MODEL = "141fba1cdaae842c816f28edc4937e8b4f0af4c8df21862ccc6b52dc567993c3"
private const val QUANT_MODEL = "10c95ea3eb9a7bb4cb8bddf6feb023250381008177ac162ce169694d05c317de"
private const val CLASS_MAP = "cdf24d193e196d9e95912a2667051ae203e92a2ba09449218ccb40ef787c6df2"

class Yamnet private constructor(
    private val interpreter: Interpreter,
    private val outputIndex: Int,
    val labels: List<String>,
) : AutoCloseable {
    private val input = ByteBuffer.allocateDirect(FRAME_SAMPLES * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
    private var reportedShape = false

    fun score(frame: FloatArray): FloatArray {
        input.clear()
        input.asFloatBuffer().put(frame)
        // Dynamic score tensors are available only after invoking.
        interpreter.runForMultipleInputsOutputs(arrayOf(input), emptyMap())
        val output = interpreter.getOutputTensor(outputIndex)
        val shape = output.shape()
        require(shape.size == 2 && shape[1] == CLASS_COUNT && shape[0] in 1..32) {
            "YAMNet scores shape 오류: ${shape.contentToString()}"
        }
        if (!reportedShape) {
            Log.i(LOG_TAG, "Allocated scores ${output.name()} FLOAT32 ${shape.contentToString()}")
            reportedShape = true
        }
        val source = output.asReadOnlyBuffer().order(ByteOrder.nativeOrder()).asFloatBuffer()
        val scores = FloatArray(CLASS_COUNT)
        repeat(shape[0]) {
            for (index in scores.indices) scores[index] += source.get()
        }
        for (index in scores.indices) {
            scores[index] /= shape[0]
            require(scores[index] in 0f..1f) { "YAMNet 비정상 점수: class $index" }
        }
        return scores
    }

    override fun close() = interpreter.close()

    companion object {
        fun open(context: Context, config: Config): Yamnet {
            val modelName = importedName(config.modelPath)
            val mapName = importedName(config.classMapPath)
            val digest = openArtifact(context, modelName).use(::sha256)
            val dynamic = when (digest) {
                FLOAT_MODEL -> true
                QUANT_MODEL -> false
                else -> error("확인된 Linux YAMNet 모델과 SHA-256이 다릅니다: $modelName")
            }
            val map = openArtifact(context, mapName).use { stream ->
                val output = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(4096)
                while (true) {
                    val count = stream.read(chunk)
                    if (count < 0) break
                    require(output.size() + count <= 64 * 1024) { "YAMNet 클래스 맵 크기 오류" }
                    output.write(chunk, 0, count)
                }
                output.toByteArray()
            }
            require(map.inputStream().use(::sha256) == CLASS_MAP) {
                "YAMNet 클래스 맵이 원본과 다릅니다: $mapName (순서와 원본 바이트 확인)"
            }
            val labels = map.toString(Charsets.UTF_8).lineSequence().drop(1).filter(String::isNotBlank)
                .mapIndexed { index, line ->
                    val fields = line.split(',', limit = 3)
                    require(fields.size == 3 && fields[0].toIntOrNull() == index) { "클래스 맵 인덱스 오류: $index" }
                    fields[2].removeSurrounding("\"").replace("\"\"", "\"")
                }.toList()
            require(labels.size == CLASS_COUNT) { "YAMNet 클래스 맵: 521행이 필요합니다" }

            val buffer = mapModel(context, modelName)
            val interpreter = Interpreter(buffer, Interpreter.Options().apply {
                setNumThreads(config.threads)
                setUseXNNPACK(false) // match Linux default CPU kernels, including dynamic graph
            })
            try {
                require(interpreter.inputTensorCount == 1) { "YAMNet 입력 텐서 개수 오류" }
                val input = interpreter.getInputTensor(0)
                val expectedName = if (dynamic) "waveform" else "waveform_binary"
                val expectedShape = intArrayOf(if (dynamic) -1 else FRAME_SAMPLES)
                require(input.dataType() == DataType.FLOAT32 && input.name() == expectedName &&
                    input.shapeSignature().contentEquals(expectedShape)) {
                    "YAMNet 입력 오류: ${input.name()} ${input.dataType()} ${input.shapeSignature().contentToString()}"
                }
                if (dynamic) interpreter.resizeInput(0, intArrayOf(FRAME_SAMPLES), true)
                interpreter.allocateTensors()
                val expectedOutput = if (dynamic) "Identity" else "tower0/network/layer32/final_output"
                val outputs = (0 until interpreter.outputTensorCount).map(interpreter::getOutputTensor)
                val index = outputs.indexOfFirst { tensor ->
                    tensor.name() == expectedOutput && tensor.dataType() == DataType.FLOAT32 &&
                        tensor.shapeSignature().lastOrNull() == CLASS_COUNT
                }
                require(index >= 0) { "YAMNet 521-class FLOAT32 scores 텐서가 없습니다" }
                Log.i(LOG_TAG, "Model $modelName sha256=$digest input=$expectedName FLOAT32 " +
                    "[$FRAME_SAMPLES] @ $SAMPLE_RATE Hz output=$expectedOutput threads=${config.threads}")
                return Yamnet(interpreter, index, labels)
            } catch (failure: Exception) {
                interpreter.close()
                throw failure
            }
        }

        private fun openArtifact(context: Context, name: String): InputStream {
            val file = File(context.filesDir, name)
            if (file.exists()) return file.inputStream()
            return try {
                context.assets.open(name)
            } catch (_: java.io.FileNotFoundException) {
                error("$name 파일을 앱 전용 폴더에 넣으세요")
            }
        }

        private fun mapModel(context: Context, name: String): ByteBuffer {
            val file = File(context.filesDir, name)
            if (file.exists()) return file.inputStream().use {
                it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.channel.size())
            }
            return context.assets.openFd(name).use { descriptor ->
                FileInputStream(descriptor.fileDescriptor).use {
                    it.channel.map(FileChannel.MapMode.READ_ONLY, descriptor.startOffset, descriptor.length)
                }
            }
        }

        private fun sha256(input: InputStream): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val chunk = ByteArray(32 * 1024)
            while (true) {
                val count = input.read(chunk)
                if (count < 0) break
                digest.update(chunk, 0, count)
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
