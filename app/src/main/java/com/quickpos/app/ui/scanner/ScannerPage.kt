package com.quickpos.app.ui.scanner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FlashlightOff
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quickpos.app.Page
import com.quickpos.app.Panel
import com.quickpos.app.PosModel
import com.quickpos.app.scanner.CameraArea
import com.quickpos.app.ui.components.Empty

@Composable
fun ScannerPage(vm: PosModel) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val two = maxWidth >= 700.dp || maxWidth > maxHeight * 1.2f
        val portraitCamRatio = when {
            vm.page == Page.POS && vm.billDock != 2 -> 0.25f
            vm.page == Page.POS -> 0.33f
            vm.page == Page.ENTRY -> 0.31f
            vm.page == Page.BATCH -> 0.34f
            else -> 0.43f
        }
        val scanHeight = (maxHeight * portraitCamRatio).coerceAtLeast(140.dp)
        if (two) {
            Row(Modifier.fillMaxSize()) {
                ScannerPane(vm, Modifier.weight(0.95f).fillMaxHeight())
                ScanResult(vm, Modifier.weight(1.2f).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                ScannerPane(vm, Modifier.fillMaxWidth().height(scanHeight))
                ScanResult(vm, Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

@Composable
internal fun ScannerPane(vm: PosModel, mod: Modifier) {
    Column(mod) {
        CameraArea(vm, Modifier.weight(1f).fillMaxWidth())
        Surface {
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 38.dp).padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = { vm.changeLight() },
                        modifier = Modifier.heightIn(min = 34.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(if (vm.light) Icons.Outlined.FlashlightOff else Icons.Outlined.FlashlightOn, null, Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (vm.light) "关灯" else "补光", fontSize = 13.sp, maxLines = 1)
                    }
                    TextButton(
                        onClick = { vm.paused = !vm.paused; vm.gate.interrupt() },
                        modifier = Modifier.heightIn(min = 34.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(if (vm.paused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause, null, Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (vm.paused) "继续" else "暂停", fontSize = 13.sp, maxLines = 1)
                    }
                    TextButton(
                        onClick = { if (!vm.busy) vm.panel = Panel.MANUAL },
                        modifier = Modifier.heightIn(min = 34.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Outlined.Keyboard, null, Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("手输条码", fontSize = 13.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ScanResult(vm: PosModel, mod: Modifier) {
    Column(mod) {
        when (vm.page) {
            Page.POS -> MixedBillView(vm)
            Page.BATCH -> BatchView(vm)
            Page.LOCATE -> Empty("扫码查看或修改商品资料")
            else -> EntryView(vm)
        }
    }
}
