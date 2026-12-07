package com.example.platformer

import android.os.Bundle
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var game: GameView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // сцена строится кодом — layout-файлы и ресурсы не нужны
        val root = FrameLayout(this)
        game = GameView(this)
        root.addView(
            game,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(root)

        game.onLevelDone = { /* экран победы рисует сам GameView */ }
        game.onDeath = { /* экран проигрыша рисует сам GameView */ }
    }
}
