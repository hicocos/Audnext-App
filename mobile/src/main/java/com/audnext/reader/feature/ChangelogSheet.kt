package com.audnext.reader.feature

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.audnext.reader.BuildConfig
import com.audnext.reader.R
import com.audnext.reader.update.*
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ChangelogSheet(
    catalog: List<AndroidRelease>,
    close: () -> Unit,
    visit: (String) -> Unit,
) {
    val assets = LocalContext.current.assets
    val entries by
        produceState<List<ChangelogEntry>>(emptyList(), catalog) {
            value =
                withContext(Dispatchers.IO) {
                    val text =
                        try {
                            assets.open("CHANGELOG.md").bufferedReader().use { it.readText() }
                        } catch (_: IOException) {
                            ""
                        }
                    changelog(text, catalog)
                }
        }
    Sheet("更新日志", close) {
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            items(entries, key = { it.version }) { entry ->
                Column(Modifier.padding(vertical = 8.dp)) {
                    VersionHeader(entry) { visit("$PROJECT/releases/tag/${entry.version}") }
                    Column(
                        Modifier.padding(top = 3.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        entry.changes.forEach { change ->
                            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                Text(
                                    "•",
                                    Modifier.alignByBaseline().clearAndSetSemantics {},
                                    color = colors.primary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    change,
                                    Modifier.alignByBaseline(),
                                    fontSize = 15.sp,
                                    lineHeight = 23.sp,
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(
                    thickness = .5.dp,
                    color = colors.outlineVariant.copy(alpha = .65f),
                )
            }
            item {
                TextButton(
                    { visit("$PROJECT/releases") },
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                ) {
                    Text("在 GitHub 查看全部版本")
                    Spacer(Modifier.width(6.dp))
                    ReaderIcon(R.drawable.ic_open_in_new, null, Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun VersionHeader(entry: ChangelogEntry, open: () -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = "打开发布页", onClick = open)
            .semantics { heading() }
            .heightIn(min = 48.dp)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Text(entry.version, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            if (entry.version == BuildConfig.VERSION_NAME.substringBefore('-')) {
                Text(
                    "当前版本",
                    Modifier.background(colors.primaryContainer, CircleShape)
                        .padding(horizontal = 9.dp, vertical = 2.dp),
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = colors.onPrimaryContainer,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (entry.date.isNotEmpty()) Hint(entry.date)
            ReaderIcon(R.drawable.ic_open_in_new, null, Modifier.size(16.dp), tint = muted)
        }
    }
}
