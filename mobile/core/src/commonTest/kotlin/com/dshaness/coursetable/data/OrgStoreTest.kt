package com.dshaness.coursetable.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 组织的本地存储：创建 / 导入 / 删除都要能落盘，删除后 JSON 里不能留下任何痕迹。 */
class OrgStoreTest {

    private class MemoryFile(var text: String = "") : TextFileStore {
        override val exists: Boolean get() = text.isNotEmpty()
        override fun readText(): String = text
        override fun writeText(text: String) {
            this.text = text
        }
    }

    @Test
    fun `创建组织会落盘并拒绝空名与同名`() {
        val file = MemoryFile()
        val store = OrgStore(file)
        val org = assertNotNull(store.createOrganization("  算法小组  "))
        assertEquals("算法小组", org.name)
        assertTrue(file.text.contains("算法小组"))

        assertNull(store.createOrganization("   "))
        assertNull(store.createOrganization("算法小组"))
        assertEquals(1, store.current.organizations.size)
    }

    @Test
    fun `导入成员后同班同名会更新而不是新增一行`() {
        val file = MemoryFile()
        val store = OrgStore(file)
        val org = assertNotNull(store.createOrganization("课表互助"))

        val first = store.addMember(org.id, OrgFixtures.member(), epochMs = 100)
        assertTrue(first is OrgMemberImport.Added)
        val second = store.addMember(org.id, OrgFixtures.member(courses = emptyList()), epochMs = 200)
        assertTrue(second is OrgMemberImport.Updated)

        val members = assertNotNull(store.organization(org.id)).members
        assertEquals(1, members.size)
        assertEquals("张三", members.first().name)
        assertTrue(members.first().courses.isEmpty())
        assertEquals(200, members.first().importedAtEpochMs)
    }

    @Test
    fun `同班同名以外的人各自保留`() {
        val store = OrgStore(MemoryFile())
        val org = assertNotNull(store.createOrganization("小组"))
        store.addMember(org.id, OrgFixtures.member(name = "张三", className = "计科2301"))
        store.addMember(org.id, OrgFixtures.member(name = "张三", className = "计科2302"))
        store.addMember(org.id, OrgFixtures.member(name = "李四", className = "计科2301"))
        assertEquals(3, assertNotNull(store.organization(org.id)).members.size)
    }

    @Test
    fun `删除成员后 JSON 里不再有他的名字`() {
        val file = MemoryFile()
        val store = OrgStore(file)
        val org = assertNotNull(store.createOrganization("小组"))
        val imported = store.addMember(org.id, OrgFixtures.member(name = "李四"), epochMs = 1)
        val member = (imported as OrgMemberImport.Added).member
        assertTrue(file.text.contains("李四"))

        store.removeMember(org.id, member.id)
        assertTrue(store.organization(org.id)!!.members.isEmpty())
        assertFalse(file.text.contains("李四"))
    }

    @Test
    fun `退出组织会把成员一起清干净并落盘`() {
        val file = MemoryFile()
        val store = OrgStore(file)
        val org = assertNotNull(store.createOrganization("小组"))
        store.addMember(org.id, OrgFixtures.member(name = "王小明", className = "软件2302"))
        assertTrue(file.text.contains("王小明"))

        store.deleteOrganization(org.id)
        assertTrue(store.current.organizations.isEmpty())
        assertFalse(file.text.contains("王小明"))
        assertFalse(file.text.contains("小组"))
    }

    @Test
    fun `我的姓名班级会保留并去掉首尾空白`() {
        val file = MemoryFile()
        val store = OrgStore(file)
        store.setSelfIdentity("  张三 ", " 计科2301 ")
        assertEquals("张三", store.current.selfName)
        assertEquals("计科2301", store.current.selfClassName)

        // 重新打开（同一个文件）还能读回来
        val reopened = OrgStore(file)
        assertEquals("张三", reopened.current.selfName)
        assertEquals("计科2301", reopened.current.selfClassName)
    }

    @Test
    fun `文件损坏时退回空数据而不是崩溃`() {
        val store = OrgStore(MemoryFile("{这不是 json"))
        assertTrue(store.current.organizations.isEmpty())
        assertEquals("", store.current.selfName)
    }
}
