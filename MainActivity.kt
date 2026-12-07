
package com.vex.chessliveanalyzer

import android.app.Activity
import android.os.Bundle
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import android.view.View
import android.widget.*
import kotlin.concurrent.thread

private const val START_FEN =
    "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

class MainActivity : Activity() {

    private lateinit var fen: EditText
    private lateinit var output: TextView
    private lateinit var board: ChessBoard
    private lateinit var depth: SeekBar
    private lateinit var runButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 16)
        }

        layout.addView(TextView(this).apply {
            text = "CHESS POSITION ANALYZER"
            textSize = 21f
        })

        layout.addView(TextView(this).apply {
            text = "FEN position"
        })

        fen = EditText(this).apply {
            setText(START_FEN)
            textSize = 12f
            minLines = 2
        }
        layout.addView(fen)

        val depthText = TextView(this).apply {
            text = "Depth: 14"
        }
        layout.addView(depthText)

        depth = SeekBar(this).apply {
            max = 18
            progress = 10

            setOnSeekBarChangeListener(
                object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(
                        seekBar: SeekBar?,
                        progress: Int,
                        fromUser: Boolean
                    ) {
                        depthText.text = "Depth: ${progress + 4}"
                    }

                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                }
            )
        }
        layout.addView(depth)

        runButton = Button(this).apply {
            text = "ANALYZE POSITION"
            setOnClickListener { analyze() }
        }
        layout.addView(runButton)

        board = ChessBoard(this)
        layout.addView(
            board,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        output = TextView(this).apply {
            text = "Ready to analyze."
            textSize = 15f
        }
        layout.addView(output)

        setContentView(layout)
    }

    private fun analyze() {
        val position = fen.text.toString().trim()

        if (position.split(Regex("\\s+")).size < 4) {
            output.text = "Invalid FEN position."
            return
        }

        runButton.isEnabled = false
        output.text = "Analyzing position..."

        board.position = position
        board.best = null

        thread {
            try {
                val engine = Stockfish(this)
                val result = engine.go(position, depth.progress + 4)
                engine.stop()

                runOnUiThread {
                    board.best = result.first
                    output.text =
                        "Best move: ${result.first ?: "None"}\n${result.second}"
                    runButton.isEnabled = true
                }

            } catch (e: Exception) {
                runOnUiThread {
                    output.text = "Engine error: ${e.message}"
                    runButton.isEnabled = true
                }
            }
        }
    }
}

private class Stockfish(private val activity: Activity) {

    private val process: Process
    private val writer: java.io.BufferedWriter
    private val reader: java.io.BufferedReader

    init {
        val file = java.io.File(activity.filesDir, "stockfish")

        if (!file.exists()) {
            activity.assets.open("stockfish").use { input ->
                file.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
        }

        file.setExecutable(true, true)

        process = ProcessBuilder(file.absolutePath)
            .directory(activity.filesDir)
            .redirectErrorStream(true)
            .start()

        writer = process.outputStream.bufferedWriter()
        reader = process.inputStream.bufferedReader()
    }

    private fun send(command: String) {
        writer.write(command)
        writer.newLine()
        writer.flush()
    }

    private fun until(token: String) {
        val deadline = System.currentTimeMillis() + 15000

        while (System.currentTimeMillis() < deadline) {
            val line = reader.readLine()
                ?: error("Stockfish process exited.")

            if (line.contains(token)) return
        }

        error("Timeout waiting for $token")
    }

    fun go(fen: String, depth: Int): Pair<String?, String> {
        send("uci")
        until("uciok")

        send("isready")
        until("readyok")

        send("setoption name Threads value 2")
        send("setoption name Hash value 96")

        send("position fen $fen")
        send("go depth $depth")

        var best: String? = null
        var details = ""

        val deadline = System.currentTimeMillis() + 90000

        while (System.currentTimeMillis() < deadline) {
            val line = reader.readLine() ?: break

            if (line.startsWith("info ")) {
                val score = Regex("""score (cp|mate) (-?\d+)""")
                    .find(line)

                val pv = Regex("""\bpv (.+)$""")
                    .find(line)?.groupValues?.get(1)

                val currentDepth = Regex("""\bdepth (\d+)""")
                    .find(line)?.groupValues?.get(1)

                if (score != null) {
                    val value = score.groupValues[2].toInt()

                    val evaluation =
                        if (score.groupValues[1] == "mate") {
                            "Mate in $value"
                        } else {
                            String.format("%+.2f", value / 100.0)
                        }

                    details = """
                        Evaluation: $evaluation
                        Depth: ${currentDepth ?: "?"}
                        Principal variation: ${pv ?: ""}
                    """.trimIndent()
                }
            }

            if (line.startsWith("bestmove ")) {
                best = line.split(" ").getOrNull(1)
                    ?.takeIf { it != "(none)" }
                break
            }
        }

        return best to details
    }

    fun stop() {
        try {
            send("quit")
        } catch (_: Exception) {
        }

        process.destroy()
    }
}

private class ChessBoard(context: android.content.Context) : View(context) {

    var position = START_FEN
        set(value) {
            field = value
            invalidate()
        }

    var best: String? = null
        set(value) {
            field = value
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val pieces = mapOf(
        'K' to "♔",
        'Q' to "♕",
        'R' to "♖",
        'B' to "♗",
        'N' to "♘",
        'P' to "♙",
        'k' to "♚",
        'q' to "♛",
        'r' to "♜",
        'b' to "♝",
        'n' to "♞",
        'p' to "♟"
    )

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val size = minOf(width.toFloat(), height.toFloat())
        val x0 = (width - size) / 2f
        val y0 = (height - size) / 2f
        val cell = size / 8f

        val rows = position.substringBefore(' ').split('/')

        for (r in 0..7) {
            var file = 0

            for (ch in rows.getOrElse(r) { "" }) {
                if (ch.isDigit()) {
                    val count = ch.digitToInt()

                    repeat(count) {
                        drawSquare(canvas, x0, y0, cell, r, file)
                        file++
                    }
                } else {
                    drawSquare(canvas, x0, y0, cell, r, file)

                    paint.color =
                        if (ch.isUpperCase()) Color.WHITE else Color.BLACK

                    paint.textSize = cell * 0.72f
                    paint.textAlign = Paint.Align.CENTER

                    canvas.drawText(
                        pieces[ch] ?: "",
                        x0 + (file + 0.5f) * cell,
                        y0 + (r + 0.76f) * cell,
                        paint
                    )

                    file++
                }
            }
        }

        drawBestMove(canvas, x0, y0, cell)
    }

    private fun drawSquare(
        canvas: Canvas,
        x0: Float,
        y0: Float,
        cell: Float,
        row: Int,
        file: Int
    ) {
        paint.color =
            if ((row + file) % 2 == 0)
                Color.rgb(240, 217, 181)
            else
                Color.rgb(181, 136, 99)

        canvas.drawRect(
            x0 + file * cell,
            y0 + row * cell,
            x0 + (file + 1) * cell,
            y0 + (row + 1) * cell,
            paint
        )
    }

    private fun drawBestMove(
        canvas: Canvas,
        x0: Float,
        y0: Float,
        cell: Float
    ) {
        val move = best ?: return

        if (move.length < 4) return

        val start = square(move.substring(0, 2)) ?: return
        val end = square(move.substring(2, 4)) ?: return

        val sx = x0 + (start.second + 0.5f) * cell
        val sy = y0 + (start.first + 0.5f) * cell

        val ex = x0 + (end.second + 0.5f) * cell
        val ey = y0 + (end.first + 0.5f) * cell

        paint.color = Color.rgb(20, 160, 65)
        paint.strokeWidth = cell * 0.09f
        paint.strokeCap = Paint.Cap.ROUND

        canvas.drawLine(sx, sy, ex, ey, paint)

        val angle = kotlin.math.atan2(
            (ey - sy).toDouble(),
            (ex - sx).toDouble()
        )

        val arrowLength = cell * 0.28f
        val spread = Math.toRadians(30.0)

        val x1 = ex - arrowLength * kotlin.math.cos(angle - spread).toFloat()
        val y1 = ey - arrowLength * kotlin.math.sin(angle - spread).toFloat()

        val x2 = ex - arrowLength * kotlin.math.cos(angle + spread).toFloat()
        val y2 = ey - arrowLength * kotlin.math.sin(angle + spread).toFloat()

        canvas.drawLine(ex, ey, x1, y1, paint)
        canvas.drawLine(ex, ey, x2, y2, paint)
    }

    private fun square(value: String): Pair<Int, Int>? {
        if (
            value.length != 2 ||
            value[0] !in 'a'..'h' ||
            value[1] !in '1'..'8'
        ) return null

        return Pair(
            8 - value[1].digitToInt(),
            value[0] - 'a'
        )
    }
}
