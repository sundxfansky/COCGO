package com.coc.suncode.core.data.village

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/** Send the work projection separately from the full details that load when a row opens. */
internal fun JsonObject.addVillageSummary(snapshot: JsonObject) {
    snapshot.get("tag")?.let { add("tag", it) }
    val workItems = JsonArray()
    for (value in snapshot.getAsJsonArray("items")) {
        val item = value.asJsonObject
        val group = item.get("group").asString
        val id = item.get("id").asInt
        if ((group == "buildings" && id in workBuildingIds) ||
            group == "helpers" || (item.has("seconds") && group in workGroups)
        ) workItems.add(item)
    }
    add("work", JsonObject().apply {
        for (key in listOf("townHall", "timestamp", "boosts")) snapshot.get(key)?.let { add(key, it) }
        add("items", workItems)
    })
}

private val workBuildingIds = setOf(1000007, 1000015, 1000064)
private val workGroups = setOf("buildings", "traps", "heroes", "guardians", "units", "spells", "siege_machines")
