package com.zcshou.gogogo.run.data.db

import com.zcshou.gogogo.run.engine.PaceStrategy

data class RunPreset(
    val targetKm: Float,
    val paceSecPerKm: Int,
    val laneDrift: Boolean,
    val cooldown: Boolean,
    val reverseDirection: Boolean,
    val paceStrategy: PaceStrategy,
    val randomStart: Boolean
)

fun RunRouteEntity.preset() = RunPreset(
    lastTargetDistanceKm, lastTargetPaceSecPerKm, lastSmartJitterEnabled,
    lastCooldown, lastReverseDirection, PaceStrategy.fromName(lastPaceStrategy),
    isClosedLoop && lastRandomStart
)
