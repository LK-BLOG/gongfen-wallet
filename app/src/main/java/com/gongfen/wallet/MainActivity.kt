package com.gongfen.wallet

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.ui.graphics.toArgb
import com.gongfen.wallet.ui.GongfenApp
import com.gongfen.wallet.ui.WalletViewModel
import com.gongfen.wallet.ui.theme.Bg
import com.gongfen.wallet.ui.theme.GongfenTheme

class MainActivity : ComponentActivity() {
    private val container get() = (application as WalletApp).container
    private val walletViewModel: WalletViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Bg.toArgb(), Bg.toArgb()),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.WHITE, android.graphics.Color.WHITE)
        )
        setContent {
            GongfenTheme { GongfenApp(walletViewModel) }
        }
    }

    // 只兜底物理返回键；侧滑返回完全是 Compose 自绘，不碰原生返回手势 API。
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (walletViewModel.canGoBack()) walletViewModel.pop() else super.onBackPressed()
    }

    override fun onStart() {
        super.onStart()
        container.realtime.start()
    }

    override fun onStop() {
        container.realtime.stop()
        super.onStop()
    }
}
