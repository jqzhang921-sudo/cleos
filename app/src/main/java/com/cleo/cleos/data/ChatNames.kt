package com.cleo.cleos.data

import com.cleo.cleos.data.db.CompanionEntity

/** Local labels follow the same identity across backups, never an ID reused by another TA. */
object ChatNames {
    fun key(id: Long, createdAt: Long) = "$id:$createdAt"
    fun key(ta: CompanionEntity) = key(ta.id, ta.createdAt)
    fun clean(raw: String): String {
        val value = raw.replace('\n', ' ').replace('\r', ' ').trim()
        return value.take(value.offsetByCodePoints(0, minOf(32, value.codePointCount(0, value.length))))
    }
    fun update(names: Map<String, String>, key: String, raw: String): Map<String, String> {
        val value = clean(raw)
        return if (value.isEmpty()) names - key else names + (key to value)
    }
    fun forBackup(names: Map<String, String>, companions: List<CompanionEntity>) =
        companions.mapNotNull { ta ->
            val key = key(ta)
            names[key]?.let(::clean)?.takeIf { it.isNotBlank() }?.let { key to it }
        }.toMap()

    fun display(settings: AppSettings?, ta: CompanionEntity) =
        settings?.chatRemarks?.get(key(ta))?.takeIf { it.isNotBlank() } ?: ta.name
}
