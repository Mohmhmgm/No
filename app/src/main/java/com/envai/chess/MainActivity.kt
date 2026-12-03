package com.envai.chess

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Background = Color(0xFF10151D)
private val Panel = Color(0xFF1B2430)
private val Gold = Color(0xFFD7AE62)
private val LightSquare = Color(0xFFE6D8BC)
private val DarkSquare = Color(0xFF71816F)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { EnvaiChessApp() }
    }
}

@Composable
private fun EnvaiChessApp() {
    var selected by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var status by remember { mutableStateOf("White to move") }
    var themeName by remember { mutableStateOf("Classic") }
    var showSettings by remember { mutableStateOf(false) }
    var board by remember { mutableStateOf(initialBoard()) }

    MaterialTheme(colorScheme = darkColorScheme(
        background = Background, surface = Panel, primary = Gold,
        onBackground = Color.White, onSurface = Color.White
    )) {
        Surface(Modifier.fillMaxSize(), color = Background) {
            Column(
                Modifier.fillMaxSize().padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("ENVAI", color = Gold, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp)
                        Text("CHESS", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Black)
                    }
                    TextButton(onClick = { showSettings = true }) { Text("⚙ Settings", color = Gold) }
                }
                Spacer(Modifier.height(20.dp))
                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("♔  WHITE", color = Color.White, fontWeight = FontWeight.Bold)
                        Text(status, color = Gold, fontSize = 12.sp)
                        Text("BLACK  ♚", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(16.dp))
                ChessBoard(board, selected, onSquare = { r, c ->
                    val piece = board[r][c]
                    val current = selected
                    if (current == null) {
                        if (piece != null) selected = r to c
                    } else {
                        if (current == (r to c)) selected = null
                        else {
                            val updated = board.map { it.toMutableList() }.toMutableList()
                            updated[r][c] = updated[current.first][current.second]
                            updated[current.first][current.second] = null
                            board = updated.map { it.toList() }
                            selected = null
                            status = "Move played • White to move"
                        }
                    }
                })
                Spacer(Modifier.height(18.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionTile("New game", Modifier.weight(1f)) {
                        board = initialBoard(); selected = null; status = "White to move"
                    }
                    ActionTile("Undo", Modifier.weight(1f)) {
                        status = "Undo is being added in the next engine module"
                    }
                    ActionTile("Play mode", Modifier.weight(1f)) {
                        status = "Choose a mode in the next update"
                    }
                }
                Spacer(Modifier.weight(1f))
                Text("ENVAI CHESS  •  PLAY BEYOND LIMITS", color = Color(0xFF687585), fontSize = 10.sp, letterSpacing = 2.sp)
            }
        }
        if (showSettings) {
            AlertDialog(
                onDismissRequest = { showSettings = false },
                containerColor = Panel,
                title = { Text("Board theme", color = Color.White) },
                text = {
                    Column {
                        listOf("Classic", "Forest", "Ocean", "Midnight", "Sand").forEach { name ->
                            TextButton(onClick = { themeName = name }) {
                                Text(if (themeName == name) "✓ $name" else name, color = Gold)
                            }
                        }
                        Text("Selected: $themeName", color = Color.LightGray, fontSize = 12.sp)
                    }
                },
                confirmButton = { TextButton(onClick = { showSettings = false }) { Text("Done", color = Gold) } }
            )
        }
    }
}

@Composable
private fun ChessBoard(
    board: List<List<String?>>,
    selected: Pair<Int, Int>?,
    onSquare: (Int, Int) -> Unit
) {
    Column(Modifier.fillMaxWidth().aspectRatio(1f)) {
        for (r in 0..7) {
            Row(Modifier.weight(1f)) {
                for (c in 0..7) {
                    val isSelected = selected == (r to c)
                    val piece = board[r][c]
                    Box(
                        Modifier.weight(1f).fillMaxHeight()
                            .background(if (isSelected) Gold else if ((r + c) % 2 == 0) LightSquare else DarkSquare)
                            .clickable { onSquare(r, c) },
                        contentAlignment = Alignment.Center
                    ) {
                        if (piece != null) Text(piece, fontSize = 31.sp)
                        if (r == 7) Text(('a' + c).toString(), Modifier.align(Alignment.BottomEnd).padding(2.dp), color = if ((r+c)%2==0) DarkSquare else LightSquare, fontSize = 8.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionTile(label: String, modifier: Modifier = Modifier, action: () -> Unit) {
    Card(
        modifier = modifier.height(54.dp).clickable { action() },
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(12.dp)
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(label, color = Gold, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
        }
    }
}

private fun initialBoard(): List<List<String?>> {
    val rows = MutableList(8) { MutableList<String?>(8) { null } }
    val black = listOf("♜", "♞", "♝", "♛", "♚", "♝", "♞", "♜")
    val white = listOf("♖", "♘", "♗", "♕", "♔", "♗", "♘", "♖")
    for (c in 0..7) {
        rows[0][c] = black[c]; rows[1][c] = "♟"
        rows[6][c] = "♙"; rows[7][c] = white[c]
    }
    return rows.map { it.toList() }
}
