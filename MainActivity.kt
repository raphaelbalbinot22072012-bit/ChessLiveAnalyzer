package com.example.chessanalyzer

import android.app.Activity
import android.os.Bundle
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import kotlin.concurrent.thread

private const val START_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

class MainActivity : Activity() {
    private lateinit var fen: EditText
    private lateinit var status: TextView
    private lateinit var board: ChessBoard
    private lateinit var analyze: Button
    private lateinit var depth: SeekBar

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16, 16, 16, 16) }
        root.addView(TextView(this).apply { text = "CHESS POSITION ANALYZER"; textSize = 20f })
        root.addView(TextView(this).apply { text = "Paste a FEN position" })
        fen = EditText(this).apply { setText(START_FEN); textSize = 12f; minLines = 2 }
        root.addView(fen)
        val depthLabel = TextView(this).apply { text = "Search depth: 14" }
        root.addView(depthLabel)
        depth = SeekBar(this).apply {
            max = 18; progress = 10
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) { depthLabel.text = "Search depth: ${progress + 4}" }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        root.addView(depth)
        analyze = Button(this).apply { text = "ANALYZE POSITION"; setOnClickListener { analyzePosition() } }
        root.addView(analyze)
        board = ChessBoard(this)
        root.addView(board, LinearLayout.LayoutParams(-1, 0, 1f))
        status = TextView(this).apply { text = "Ready"; textSize = 15f }
        root.addView(status)
        setContentView(root)
        board.fen = START_FEN
    }

    private fun analyzePosition() {
        val position = fen.text.toString().trim()
        if (position.split(Regex("\\s+")).size < 4) { status.text = "Invalid FEN"; return }
        analyze.isEnabled = false
        status.text = "Analyzing with Stockfish…"
        board.fen = position
        thread {
            try {
                val engine = Stockfish(this)
                val result = engine.analyze(position, depth.progress + 4)
                engine.close()
                runOnUiThread {
                    board.bestMove = result.first
                    status.text = "Best move: ${result.first ?: "none"}\n${result.second}"
                    analyze.isEnabled = true
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Engine error: ${e.message}"; analyze.isEnabled = true }
            }
        }
    }
}

private class Stockfish(private val activity: Activity) {
    private val process: Process
    private val writer: java.io.BufferedWriter
    private val reader: java.io.BufferedReader

    init {
        val binary = java.io.File(activity.filesDir, "stockfish")
        if (!binary.exists()) activity.assets.open("stockfish").use { input -> binary.outputStream().use { input.copyTo(it) } }
        binary.setExecutable(true, true)
        process = ProcessBuilder(binary.absolutePath).directory(activity.filesDir).redirectErrorStream(true).start()
        writer = process.outputStream.bufferedWriter()
        reader = process.inputStream.bufferedReader()
    }

    private fun send(command: String) { writer.write(command); writer.newLine(); writer.flush() }
    private fun waitFor(token: String) {
        val deadline = System.currentTimeMillis() + 10000
        while (System.currentTimeMillis() < deadline) {
            val line = reader.readLine() ?: error("Stockfish exited")
            if (line.contains(token)) return
        }
        error("Timed out waiting for $token")
    }

    fun analyze(position: String, depth: Int): Pair<String?, String> {
        send("uci"); waitFor("uciok")
        send("isready"); waitFor("readyok")
        send("setoption name Threads value 2")
        send("setoption name Hash value 96")
        send("position fen $position")
        send("go depth $depth")
        var best: String? = null
        var detail = ""
        val deadline = System.currentTimeMillis() + 90000
        while (System.currentTimeMillis() < deadline) {
            val line = reader.readLine() ?: break
            if (line.startsWith("info ")) {
                val score = Regex("score (cp|mate) (-?\\d+)").find(line)
                val pv = Regex("\\bpv (.+)$").find(line)?.groupValues?.get(1)
                val d = Regex("\\bdepth (\\d+)").find(line)?.groupValues?.get(1)
                if (score != null) {
                    val n = score.groupValues[2].toInt()
                    val value = if (score.groupValues[1] == "mate") "mate $n" else String.format(java.util.Locale.US, "%+.2f", n / 100.0)
                    detail = "Evaluation: $value\nDepth: ${d ?: "?"}\nLine: ${pv ?: ""}"
                }
            }
            if (line.startsWith("bestmove ")) { best = line.split(Regex("\\s+"))[1].takeIf { it != "(none)" }; break }
        }
        return best to detail
    }

    fun close() { try { send("quit") } catch (_: Exception) {}; process.destroy() }
}

private class ChessBoard(context: android.content.Context) : View(context) {
    var fen: String = START_FEN
        set(value) { field = value; invalidate() }
    var bestMove: String? = null
        set(value) { field = value; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pieces = mapOf('K' to "♔", 'Q' to "♕", 'R' to "♖", 'B' to "♗", 'N' to "♘", 'P' to "♙", 'k' to "♚", 'q' to "♛", 'r' to "♜", 'b' to "♝", 'n' to "♞", 'p' to "♟")

    override fun onDraw(canvas: Canvas) {
        val size = minOf(width.toFloat(), height.toFloat())
        val left = (width - size) / 2f; val top = (height - size) / 2f; val cell = size / 8f
        val rows = fen.substringBefore(' ').split('/')
        for (r in 0..7) {
            var f = 0
            for (ch in rows.getOrElse(r) { "" }) {
                if (ch.isDigit()) { f += ch.digitToInt(); continue }
                drawSquare(canvas, left + f * cell, top + r * cell, cell, r, f)
                paint.color = if (ch.isUpperCase()) Color.WHITE else Color.BLACK
                paint.textAlign = Paint.Align.CENTER; paint.textSize = cell * .72f
                canvas.drawText(pieces[ch] ?: "", left + (f + .5f) * cell, top + (r + .76f) * cell, paint)
                f++
            }
            while (f < 8) { drawSquare(canvas, left + f * cell, top + r * cell, cell, r, f); f++ }
        }
        val move = bestMove
        if (move != null && move.length >= 4) {
            val from = square(move.substring(0, 2)); val to = square(move.substring(2, 4))
            if (from != null && to != null) {
                val sx = left + (from.second + .5f) * cell; val sy = top + (from.first + .5f) * cell
                val ex = left + (to.second + .5f) * cell; val ey = top + (to.first + .5f) * cell
                paint.color = Color.rgb(25, 165, 65); paint.strokeWidth = cell * .09f; paint.strokeCap = Paint.Cap.ROUND
                canvas.drawLine(sx, sy, ex, ey, paint)
            }
        }
    }

    private fun square(s: String): Pair<Int, Int>? {
        if (s.length != 2 || s[0] !in 'a'..'h' || s[1] !in '1'..'8') return null
        return (8 - s[1].digitToInt()) to (s[0] - 'a')
    }
    private fun drawSquare(c: Canvas, x: Float, y: Float, size: Float, row: Int, file: Int) {
        paint.color = if ((row + file) % 2 == 0) Color.rgb(240, 217, 181) else Color.rgb(181, 136, 99)
        c.drawRect(x, y, x + size, y + size, paint)
    }
}
