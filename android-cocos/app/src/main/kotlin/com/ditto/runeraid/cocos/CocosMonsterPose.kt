package com.ditto.runeraid.cocos

import android.os.SystemClock
import androidx.annotation.Keep
import com.ditto.runeraid.net.MonsterAnimation
import com.ditto.runeraid.net.MonsterAnimator
import com.ditto.runeraid.rules.AbilityCounts
import com.ditto.runeraid.rules.Balance
import org.json.JSONObject

/** GL-thread entry points. Each visible animated monster owns one pose clock across table snapshots. */
@Keep
internal object CocosMonsterPose {
    private val actors = mutableMapOf<Int, MonsterAnimator>()
    private var nextId = 0

    @JvmStatic fun create(description: String): Int {
        val animation = MonsterAnimation.parse(description) ?: return 0
        val id = ++nextId
        actors[id] = MonsterAnimator(animation)
        return id
    }

    @JvmStatic fun remove(id: Int) { actors.remove(id) }

    @JvmStatic fun observe(id: Int, ability: Int, left: Int, windup: Int, frozen: Boolean, at: Long) {
        val actor = actors[id] ?: return
        val beats = Balance.default.ability(ability)?.let { AbilityCounts.beatStartsMs(it, windup.toLong()) }.orEmpty()
        actor.observe(ability, left, windup, frozen, beats, at)
    }

    @JvmStatic fun frame(id: Int, still: Boolean): String {
        val actor = actors[id] ?: return ""
        val art = actor.animation
        val now = SystemClock.elapsedRealtime()
        val pose = actor.frameAt(now)
        val clip = if (still) null else art.clips.getOrNull(MonsterAnimator.clipOf(pose))
        val cell = if (still) art.idle.cells.first() else MonsterAnimator.cellOf(pose)
        val rect = clip?.cell(cell) ?: art.idle.cell(cell)
        val crop = clip?.crop ?: art.idle.crop
        val wait = if (still) Int.MAX_VALUE else actor.msUntilNextChange(now).coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
        return JSONObject().put("sheet", "animations/" + (clip?.sheet ?: art.idle.sheet))
            .put("x", rect.x).put("y", rect.y).put("w", rect.w).put("h", rect.h)
            .put("left", crop.x).put("top", crop.y).put("canvas", art.canvas).put("wait", wait).toString()
    }
}
