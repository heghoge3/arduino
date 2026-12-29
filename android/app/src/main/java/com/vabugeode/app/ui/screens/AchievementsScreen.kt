package com.vabugeode.app.ui.screens

import com.vabugeode.app.data.switchValue
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vabugeode.app.achievements.*
import com.vabugeode.app.data.HikeSummary
import com.vabugeode.app.ui.AppViewModel
import com.vabugeode.app.ui.components.*
import com.vabugeode.app.ui.theme.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun Rarity.color():Color=when(this){
    Rarity.COMMON->Color(0xFFA8ADB5);Rarity.UNCOMMON->Color(0xFF57D68D);Rarity.RARE->Color(0xFFFF7866)
    Rarity.EPIC->Color(0xFFC080FF);Rarity.LEGENDARY->Color(0xFFFFC247)
}
private fun BadgeGroup.icon()=when(this){
    BadgeGroup.ROUTE->Icons.Default.Route;BadgeGroup.STEPS->Icons.Default.DirectionsWalk
    BadgeGroup.JOURNAL->Icons.Default.MenuBook;BadgeGroup.TIME->Icons.Default.Schedule
    BadgeGroup.CALENDAR->Icons.Default.CalendarMonth;BadgeGroup.LIGHT->Icons.Default.WbTwilight
    BadgeGroup.GEO->Icons.Default.Explore;BadgeGroup.WEATHER->Icons.Default.Sensors
    BadgeGroup.MARKS->Icons.Default.Bookmark;BadgeGroup.SIGNAL->Icons.Default.SatelliteAlt
}

@Composable
fun AchievementsScreen(vm:AppViewModel,padding:PaddingValues){
    val all by vm.achievements.progress.collectAsStateWithLifecycle()
    val ready by vm.achievements.ready.collectAsStateWithLifecycle()
    AchievementCollection(all,ready,padding,vm::seeAchievement) { TrailMemoryButton(vm) }
}

/** Ни названия, ни условия, ни частичный прогресс закрытых секретов не попадают в дерево UI. */
@Composable
internal fun AchievementCollection(all:List<AchievementProgress>,ready:Boolean,padding:PaddingValues,onRead:(String)->Unit={}, memory: @Composable () -> Unit = {}){
    var filter by rememberSaveable {mutableStateOf(0)}
    val public=all.filter{!it.badge.secret}.sortedWith(compareBy({it.badge.rarity.ordinal},{AchievementCatalog.public.indexOf(it.badge)}))
    val secrets=all.filter{it.badge.secret&&it.unlocked}.sortedBy{it.badge.rarity.ordinal}
    val unlocked=all.count{it.unlocked};val secretTotal=AchievementCatalog.secretCount;val total=AchievementCatalog.total
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp, top = padding.calculateTopPadding() + 8.dp,
            end = 16.dp, bottom = padding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item{
            Panel(accent=Palette.Warn,title="Полевой архив",titleRight="$total знаков"){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Icon(Icons.Default.EmojiEvents,null,tint=Palette.Warn,modifier=Modifier.size(44.dp))
                    Spacer(Modifier.width(16.dp))
                    Column{
                        Text("$unlocked / $total",fontFamily=Fonts.Pixel,fontSize=48.sp,color=Palette.Text)
                        Text("${all.count{it.new}} новых · ${public.count{it.unlocked}} обычных · ${secrets.size} секретных",style=MaterialTheme.typography.labelSmall,color=Palette.TextDim)
                    }
                }
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(progress={unlocked.toFloat()/total},modifier=Modifier.fillMaxWidth().height(4.dp),color=Palette.Warn,trackColor=Palette.Outline)
                Spacer(Modifier.height(12.dp))
                memory()
                Text("Только выбранные походы с прибора.",style=MaterialTheme.typography.bodySmall,color=Palette.TextDim)
            }
        }
        item{
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                listOf("Все","Получены","Впереди").forEachIndexed {i,t->FilterChip(selected=filter==i,onClick={filter=i},label={Text(t)},colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Palette.Geo,selectedLabelColor=Palette.Bg,labelColor=Palette.TextDim))}
            }
        }
        if(!ready)item{Text("Читаем статистику походов…",color=Palette.TextDim)}
        Rarity.entries.forEach{tier->
            val list=public.filter{it.badge.rarity==tier&&(filter==0||(filter==1&&it.unlocked)||(filter==2&&!it.unlocked))}
            if(list.isNotEmpty()){
                item(key="tier${tier.name}"){SectionLabel("${tier.title} · ${list.count{it.unlocked}} / ${list.size}",color=tier.color())}
                items(list,key={it.badge.id}){AchievementCard(it,onRead)}
            }
        }
        if (filter != 2) item(key="secret"){
            Panel(title="Секретный архив",accent=Palette.Pdr,titleRight="${secrets.size} / $secretTotal"){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Icon(Icons.Default.Lock,null,tint=Palette.Pdr,modifier=Modifier.size(30.dp));Spacer(Modifier.width(12.dp))
                    Text("${secretTotal-secrets.size} тайн ещё не раскрыты",style=MaterialTheme.typography.titleMedium,color=Palette.Text)
                }
                Spacer(Modifier.height(8.dp))
                Text("Название и условие появятся только после выполнения. Продолжай исследовать.",style=MaterialTheme.typography.bodyMedium,color=Palette.TextDim)
            }
        }
        if (filter != 2) items(secrets,key={it.badge.id}){AchievementCard(it,onRead)}
        item{Text("Редкость отражает сложность условия. Время считается по часовому поясу телефона; пропуски записей не считаются движением. GPS-подмены не дают географических достижений.",style=MaterialTheme.typography.labelSmall,color=Palette.TextFaint)}
    }
}

@Composable
private fun AchievementCard(p:AchievementProgress,onRead:(String)->Unit){
    val b=p.badge;val color=b.rarity.color()
    val patches = LocalContext.current.getSharedPreferences("journal",0).switchValue("patches",true)
    val symbol = if(b.secret) Icons.Default.AutoAwesome else b.group.icon()
    var expanded by remember { mutableStateOf(false) }
    if (expanded) AlertDialog(
        onDismissRequest = { expanded = false },
        title = { Text(b.title) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TrailPatch(p, symbol, Modifier.size(156.dp))
                Text(b.condition)
                Text(p.counter, color = color)
                p.unlockedMs?.let { Text("Получено · ${com.vabugeode.app.ui.Fmt.dateTime(it)}") }
            }
        },
        confirmButton = { TextButton(onClick = { expanded = false }) { Text("Закрыть") } },
    )
    Panel(Modifier.fillMaxWidth().frameAction(color, shape=RectangleShape, enabled=p.new || patches){
        if(p.new) onRead(b.id)
        if(patches) expanded = true
    },accent=if(p.unlocked)color else color.copy(alpha=.6f)){
        Row(verticalAlignment=Alignment.Top){
            if(patches) TrailPatch(p, symbol, Modifier.size(52.dp)) else Box(Modifier.size(44.dp).background(color.copy(alpha=if(p.unlocked).12f else .05f)).border(1.dp,color.copy(alpha=if(p.unlocked)1f else .6f)),contentAlignment=Alignment.Center){
                Icon(symbol,null,tint=color,modifier=Modifier.size(25.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)){
                Text(b.title,style=MaterialTheme.typography.titleMedium,color=if(p.unlocked)Palette.Text else Palette.TextDim)
                Text("${b.rarity.title} · ${b.group.title}${if(p.new)" · НОВОЕ" else ""}",style=MaterialTheme.typography.labelSmall,color=color)
            }
            if(p.unlocked)Icon(Icons.Default.CheckCircle,"Получено",tint=color,modifier=Modifier.size(20.dp))
        }
        Spacer(Modifier.height(10.dp))
        Text(b.condition,style=MaterialTheme.typography.bodyMedium,color=Palette.TextDim)
        Spacer(Modifier.height(12.dp))
        LinearProgressIndicator(progress={p.fraction},modifier=Modifier.fillMaxWidth().height(3.dp).semantics{contentDescription="Прогресс достижения"},color=color,trackColor=Palette.Outline)
        Spacer(Modifier.height(7.dp))
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            Text(p.counter,style=MaterialTheme.typography.labelMedium,color=if(p.unlocked)color else Palette.TextDim)
            p.unlockedMs?.let{Text(DateTimeFormatter.ofPattern("dd.MM.yy").format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())),style=MaterialTheme.typography.labelSmall,color=Palette.TextFaint)}
        }
    }
}

@Composable
internal fun HikeStatisticsControl(vm: AppViewModel, h: HikeSummary) {
    val selected by vm.achievementHikes.collectAsStateWithLifecycle()
    val busy by vm.repo.hikeBusy.collectAsStateWithLifecycle()
    val checked = selected.any { it.device == h.device && it.hike == h.hike }
    val local = h.device.startsWith("restored:")
    var confirm by remember { mutableStateOf(false) }
    val details = "Поход будет учитываться в достижениях. На этом телефоне его нельзя будет исключить из статистики или удалить." +
        if (local) "" else " Если удалить поход с прибора через другой телефон, он исчезнет здесь при синхронизации."
    if (checked) {
        TextButton(onClick = { confirm = true }) {
            Icon(Icons.Default.Lock, null, tint = Palette.TextDim, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text("В статистике · закреплён на этом телефоне", color = Palette.TextDim)
        }
    } else {
        OutlinedButton(onClick = { confirm = true }, enabled = !h.demo && !busy, modifier = Modifier.fillMaxWidth()) {
            Text("Добавить в статистику")
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(if (checked) "Закреплён на этом телефоне" else "Закрепить на этом телефоне?") },
        text = { Text(details) },
        confirmButton = {
            if (checked) TextButton(onClick = { confirm = false }) { Text("Понятно") }
            else TextButton(enabled = !busy && !h.demo, onClick = {
                vm.includeStatistics(h)
                confirm = false
            }) { Text("Закрепить") }
        },
        dismissButton = { if (!checked) TextButton(onClick = { confirm = false }) { Text("Отмена") } },
    )
}
