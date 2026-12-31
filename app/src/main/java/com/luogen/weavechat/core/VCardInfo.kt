package com.luogen.weavechat.core

/**
 * XMPP vCard（XEP-0054 vcard-temp）的常用字段。
 *
 * 只放真正能显示/编辑的字段，避免把协议里很少用的二进制 PHOTO 也塞进来。
 * PHOTO 仍由账号头像走原来的 vcard:JID 通道，不在这个对象里重复保存。
 */
class VCardInfo {
    @JvmField var jid: String = ""
    @JvmField var nickname: String = ""
    @JvmField var fullName: String = ""
    @JvmField var firstName: String = ""
    @JvmField var lastName: String = ""
    @JvmField var middleName: String = ""
    @JvmField var organization: String = ""
    @JvmField var organizationUnit: String = ""
    @JvmField var title: String = ""
    @JvmField var role: String = ""
    @JvmField var email: String = ""
    @JvmField var phone: String = ""
    @JvmField var url: String = ""
    @JvmField var birthday: String = ""
    @JvmField var note: String = ""
    @JvmField var description: String = ""
    @JvmField var street: String = ""
    @JvmField var locality: String = ""
    @JvmField var region: String = ""
    @JvmField var pcode: String = ""
    @JvmField var country: String = ""

    /** 给资料卡用的多行文本；空字段不占行。 */
    fun lines(): String {
        val b = StringBuilder()
        fun add(label: String, value: String) {
            if (value.isNotBlank()) {
                if (b.isNotEmpty()) b.append('\n')
                b.append(label).append('：').append(value.trim())
            }
        }
        add("昵称", nickname)
        add("姓名", fullName.ifBlank {
            listOf(firstName, middleName, lastName).filter { it.isNotBlank() }.joinToString(" ")
        })
        add("简介", description)
        add("签名", note)
        add("公司", organization)
        add("部门", organizationUnit)
        add("职位", title)
        add("角色", role)
        add("邮箱", email)
        add("电话", phone)
        add("网站", url)
        add("生日", birthday)
        val addr = listOf(country, region, locality, street, pcode)
            .filter { it.isNotBlank() }.joinToString(" ")
        add("地址", addr)
        return b.toString()
    }
}
