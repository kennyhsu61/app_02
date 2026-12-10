package com.lifeadmin.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifeadmin.app.i18n.I18n
import com.lifeadmin.app.i18n.Lang
import com.lifeadmin.app.i18n.tr

/** 「語言 / Language」標題固定雙語，不論目前是哪種語言都看得懂 */
const val LANGUAGE_TITLE = "語言 / Language"

/** 選擇語言；選了不同的語言會重新啟動 APP 套用 */
@Composable
fun LanguageDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(LANGUAGE_TITLE) },
        text = {
            Column {
                Lang.entries.forEach { l ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            onDismiss()
                            I18n.switchTo(context.findActivity(), l)
                        }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(I18n.lang == l, onClick = {
                            onDismiss()
                            I18n.switchTo(context.findActivity(), l)
                        })
                        Text(l.label, fontSize = 16.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("取消")) } }
    )
}

/** 登入 / 註冊畫面右上角的語言按鈕 */
@Composable
fun LanguageButton(modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }, modifier = modifier) { Text("🌐 " + I18n.lang.label) }
    if (open) LanguageDialog { open = false }
}
