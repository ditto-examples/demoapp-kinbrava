package com.ditto.runeraid.android

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ditto.runeraid.net.CharacterRoster
import com.ditto.runeraid.net.HeroCharacter
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.PlayerNames

// Spellbook ink and parchment colors (twins of RRNet's Ink).
private val InkText = Color(0xFF3B2617)
private val InkFaded = Color(0xFF6B4F33)
private val InkRed = Color(0xFF9E211A)
private val InkGold = Color(0xFFB8851F)
private val Leather = Color(0xFF29170F)

/** A pixel-art button (PixelLab button_frame, 9-slice) with a Pixelify label. */
@Composable
fun PixelButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, compact: Boolean = false, tint: Color = GoldPublic, forwardIcon: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.55f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = text },
        contentAlignment = Alignment.Center,
    ) {
        FramePanelPublic("button_frame", Modifier.matchParentSize(), pixelDp = if (compact) 0.35f else 0.45f)
        Row(
            Modifier.padding(horizontal = if (compact) 22.dp else 30.dp, vertical = if (compact) 14.dp else 20.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // The same "forward" glyph the iOS button uses (SF Symbol forward.fill): two triangles.
            if (forwardIcon) {
                val iconColor = if (enabled) tint else MutedPublic
                androidx.compose.foundation.Canvas(Modifier.size(if (compact) 14.dp else 18.dp)) {
                    val w = size.width / 2f
                    for (i in 0..1) {
                        val path = androidx.compose.ui.graphics.Path().apply {
                            moveTo(i * w, 0f); lineTo(i * w + w, size.height / 2f); lineTo(i * w, size.height); close()
                        }
                        drawPath(path, iconColor)
                    }
                }
            }
            Text(
                text, color = if (enabled) tint else MutedPublic, fontWeight = FontWeight.Bold,
                fontSize = if (compact) 15.sp else 19.sp, maxLines = 1,
            )
        }
    }
}

/** Class emblem (PixelLab class_<id> icon). */
@Composable
fun ClassEmblem(classId: String, sizeDp: Int) {
    val image = remember(classId) { Portraits.icon("class_$classId") }
    if (image != null) Image(image, null, filterQuality = FilterQuality.None, modifier = Modifier.size(sizeDp.dp))
    else Box(Modifier.size(sizeDp.dp))
}

/** "YOUR HEROES": one card per saved hero (tap to play as them, long-press to edit), plus a new-hero card. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HeroShelf(state: CharacterRoster.State, roster: CharacterRoster, balance: Balance, onCreate: () -> Unit, onEdit: (HeroCharacter) -> Unit) {
    if (state.characters.isEmpty()) {
        Text("Every adventure starts with a hero.", color = MutedPublic, fontSize = 15.sp)
        PixelButton("CREATE YOUR HERO", Modifier.fillMaxWidth(), onClick = onCreate)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("YOUR HEROES", color = MutedPublic, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1f))
        state.selected?.let { hero ->
            Text("Edit ${hero.name}", color = GoldPublic, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.clickable { onEdit(hero) }.padding(4.dp))
        }
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp)) {
        items(state.characters, key = { it.id }, contentType = { "hero" }) { hero ->
            val selected = hero.id == state.selectedId
            val className = runCatching { balance.heroClass(hero.classId).name }.getOrDefault(hero.classId)
            Box(
                Modifier.width(136.dp)
                    .shadow(if (selected) 10.dp else 0.dp, RoundedCornerShape(10.dp), ambientColor = GoldPublic, spotColor = GoldPublic)
                    .alpha(if (selected) 1f else 0.8f)
                    .combinedClickable(onClick = { roster.select(hero.id) }, onLongClick = { onEdit(hero) })
                    .semantics { contentDescription = "${hero.name}, $className" + if (selected) ", playing" else "" },
            ) {
                FramePanelPublic("hero_card_frame", Modifier.matchParentSize())
                Column(
                    Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PortraitDotPublic(hero.portraitId, 64)
                    Text(hero.name, color = if (selected) GoldPublic else TextColorPublic, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        ClassEmblem(hero.classId, 18)
                        Text(className, color = MutedPublic, fontSize = 11.sp)
                    }
                }
                if (selected) {
                    Text("PLAYING", color = BackgroundPublic, fontWeight = FontWeight.Bold, fontSize = 10.sp,
                        modifier = Modifier.align(Alignment.TopCenter).background(GoldPublic, CircleShape).padding(horizontal = 8.dp, vertical = 2.dp))
                }
            }
        }
        item {
            Column(
                Modifier.width(104.dp).height(150.dp).border(2.dp, GoldPublic.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                    .clickable(onClickLabel = "Create a new hero", onClick = onCreate),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Text("+", color = GoldPublic, fontWeight = FontWeight.Bold, fontSize = 30.sp)
                Text("NEW\nHERO", color = GoldPublic, fontWeight = FontWeight.Bold, fontSize = 14.sp, textAlign = TextAlign.Center)
            }
        }
    }
}

/** Create or edit a hero on a spellbook page: name in ink, class emblems, portrait gallery. */
@Composable
fun SpellbookScreen(roster: CharacterRoster, balance: Balance, editing: HeroCharacter?, canDelete: Boolean, onClose: () -> Unit) {
    // Saveable: folding, unfolding or rotating mid-edit keeps the name, class and portrait.
    var name by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(editing?.name ?: "") }
    var classId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(editing?.classId ?: "warrior") }
    var portraitId by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(editing?.portraitId ?: Portraits.ids.random()) }
    var tried by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val problem = PlayerNames.problem(name)
    Box(Modifier.fillMaxSize().background(Leather).safeDrawingPadding().padding(horizontal = 8.dp, vertical = 12.dp)) {
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            // The PixelLab page's center is transparent: aged parchment underneath the frame.
            Box(Modifier.matchParentSize().padding(14.dp).background(
                androidx.compose.ui.graphics.Brush.radialGradient(listOf(Color(0xFFF2E3BF), Color(0xFFDBC28F)), radius = 1400f), RoundedCornerShape(4.dp)))
            FramePanelPublic("spellbook_page", Modifier.matchParentSize(), pixelDp = 1f)
            Column(// Clear of the leather edge and the gold clasps.
                Modifier.fillMaxWidth().padding(start = 40.dp, end = 40.dp, top = 48.dp, bottom = 52.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (editing == null) "A NEW HERO" else "THE BOOK OF ${editing.name.uppercase()}", color = InkText, fontWeight = FontWeight.Bold,
                    fontSize = 24.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                Text("Write your name, choose your calling, and show your face.", color = InkFaded, fontSize = 13.sp,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())

                InkLabel("NAME")
                BasicTextField(
                    value = name, onValueChange = { name = PlayerNames.clean(it) }, singleLine = true,
                    textStyle = TextStyle(color = InkText, fontSize = 26.sp, fontWeight = FontWeight.Bold, fontFamily = PixelifyPublic, fontFeatureSettings = NO_LIGATURES),
                    cursorBrush = SolidColor(InkRed),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    decorationBox = { inner ->
                        Column {
                            Box { if (name.isEmpty()) Text("your hero's name", color = InkFaded.copy(alpha = 0.6f), fontSize = 26.sp, fontWeight = FontWeight.Bold); inner() }
                            Box(Modifier.fillMaxWidth().height(2.dp).background(InkText.copy(alpha = 0.7f)))
                        }
                    },
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Hero name" },
                )
                if (tried && problem != null) Text(problem, color = InkRed, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                else Text("Up to ${PlayerNames.MAX_LENGTH} letters. Everyone at the table sees it.", color = InkFaded, fontSize = 11.sp)

                InkLabel("CALLING")
                balance.classes.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEach { cls ->
                            val sel = classId == cls.id
                            // Emblem above the name: fits narrow phones without breaking words.
                            Column(
                                Modifier.weight(1f)
                                    .background(if (sel) InkGold.copy(alpha = 0.25f) else Color.Transparent, RoundedCornerShape(8.dp))
                                    .border(if (sel) 3.dp else 1.dp, if (sel) InkGold else InkFaded.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                                    .selectable(selected = sel, role = Role.RadioButton) { classId = cls.id }
                                    .padding(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                ClassEmblem(cls.id, 44)
                                Text(cls.name, color = InkText, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1)
                                Text(cls.role, color = InkFaded, fontSize = 12.sp, maxLines = 1)
                            }
                        }
                    }
                }

                InkLabel("FACE · ${Portraits.name(portraitId)}")
                Portraits.ids.chunked(5).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { id ->
                            Box(
                                Modifier.weight(1f).aspectRatio(1f)
                                    .border(4.dp, if (portraitId == id) InkGold else Color.Transparent, CircleShape)
                                    .selectable(selected = portraitId == id, role = Role.RadioButton) { portraitId = id },
                                contentAlignment = Alignment.Center,
                            ) { PortraitDotPublic(id, 50) }
                        }
                        repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }

                PixelButton("SAVE", Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    tried = true
                    if (problem == null) {
                        roster.save((editing ?: HeroCharacter(name = "", classId = classId, portraitId = portraitId)).copy(name = name.trim(), classId = classId, portraitId = portraitId))
                        onClose()
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PixelButton("CLOSE THE BOOK", Modifier.weight(1f), compact = true, onClick = onClose)
                    if (editing != null && canDelete) {
                        PixelButton("DELETE", Modifier.weight(1f), compact = true, tint = Color(0xFFFF7366)) { roster.delete(editing.id); onClose() }
                    }
                }
            }
        }
    }
}

@Composable
private fun InkLabel(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        Box(Modifier.width(14.dp).height(2.dp).background(InkGold))
        Text(text, color = InkGold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        Box(Modifier.weight(1f).height(2.dp).background(InkGold.copy(alpha = 0.5f)))
    }
}
