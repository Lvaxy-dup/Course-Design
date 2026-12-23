package com.dshaness.coursetable.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

/**
 * 「我的组织」的唯一真相来源：一份本地 JSON + StateFlow，**完全离线**。
 *
 * 和 [TimetableStore] / [JwCacheStore] 走同一条 [TextFileStore] 缝：
 * 安卓落在 `noBackupFilesDir/orgs.json`（不参与云备份），iOS 落在 Documents。
 *
 * 为什么成员只存在组织里、不再单独存一份：需求里「退出组织 / 删除成员要能清干净」——
 * 组织一删，成员跟着消失；删成员则是从成员数组里移除后整份重写。没有第二份副本，
 * 也就没有「删了组织但成员还留在别处」的可能。
 */
class OrgStore(private val file: TextFileStore) {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val _data = MutableStateFlow(load())
    val data: StateFlow<OrgData> = _data.asStateFlow()

    val current: OrgData get() = _data.value

    private fun load(): OrgData = runCatching {
        if (!file.exists) return@runCatching OrgData()
        json.decodeFromString(OrgData.serializer(), file.readText())
    }.getOrElse { OrgData() }

    private fun persist(data: OrgData) {
        runCatching { file.writeText(json.encodeToString(OrgData.serializer(), data)) }
    }

    fun update(transform: (OrgData) -> OrgData) {
        val next = transform(_data.value)
        if (next == _data.value) return
        _data.value = next
        persist(next)
    }

    fun organization(id: String): Organization? =
        _data.value.organizations.firstOrNull { it.id == id }

    /**
     * 新建组织。名字会 trim + 截断；空名或同名（大小写敏感）都返回 null，由界面给提示。
     */
    fun createOrganization(name: String, epochMs: Long = 0L): Organization? {
        val normalized = normalizeOrgName(name)
        if (normalized.isEmpty()) return null
        if (_data.value.organizations.any { it.name == normalized }) return null
        val org = Organization(name = normalized, createdAtEpochMs = epochMs)
        update { it.copy(organizations = it.organizations + org) }
        return org
    }

    /** 退出 / 删除组织：连同它的全部成员一起从 JSON 里抹掉。 */
    fun deleteOrganization(id: String) = update { data ->
        data.copy(organizations = data.organizations.filterNot { it.id == id })
    }

    /**
     * 扫码导入一位成员。同班同名视为同一个人：更新课表并返回 [OrgMemberImport.Updated]，
     * 不会在列表里出现两行。
     */
    fun addMember(
        orgId: String,
        member: OrgMember,
        epochMs: Long = 0L,
    ): OrgMemberImport? {
        if (member.name.isBlank()) return null
        val org = organization(orgId) ?: return null
        val incoming = member.copy(importedAtEpochMs = epochMs)
        val existing = org.members.firstOrNull { it.samePersonAs(incoming) }
        val updatedOrg = if (existing != null) {
            org.copy(members = org.members.map { if (it.id == existing.id) incoming.copy(id = existing.id) else it })
        } else {
            org.copy(members = org.members + incoming)
        }
        update { data ->
            data.copy(organizations = data.organizations.map { if (it.id == orgId) updatedOrg else it })
        }
        return if (existing != null) OrgMemberImport.Updated(incoming) else OrgMemberImport.Added(incoming)
    }

    /** 删除某个成员（只删这一条，组织不动）。 */
    fun removeMember(orgId: String, memberId: String) = update { data ->
        data.copy(
            organizations = data.organizations.map { org ->
                if (org.id == orgId) org.copy(members = org.members.filterNot { it.id == memberId }) else org
            },
        )
    }

    /** 「我」在二维码里写什么名字 / 班级。本机保存，不上报。 */
    fun setSelfIdentity(name: String, className: String) = update {
        it.copy(selfName = name.trim(), selfClassName = className.trim())
    }
}
