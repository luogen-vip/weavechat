package com.luogen.weavechat.core;

/** 搜索到的用户 / 联系人。 */
public class UserInfo {
    public String id = "";
    public String name = "";
    public String avatar = "";
    public String presence = "";
    public boolean friend = false;
    /** 群成员权限：创建者 / 管理员 / 普通成员 */
    public boolean creator = false;
    public boolean admin = false;
    public int power = 0;
}
