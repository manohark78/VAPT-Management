package com.company.vapt.user.service;

/** SQL fragments for trusted aliases and bind markers only. Avoid a per-finding directory lookup. */
public final class FindingScope {
    private FindingScope() {}

    public static String identity(String column, String userId) {
        return "lower(trim(" + column + ")) in (" + aliases(userId) + ")";
    }

    private static String aliases(String userId) {
        return "select distinct v.key from app_user u cross join lateral (values (lower(trim(u.email))),"
                + "(case when nullif(trim(u.full_name),'') is not null and lower(trim(u.full_name))"
                + " not in ('unidentified','unknown','n/a','na','-','unmapped') and position('@' in u.full_name)=0"
                + " and not exists(select 1 from app_user x where lower(trim(x.full_name))=lower(trim(u.full_name)) and x.id<>u.id)"
                + " then lower(trim(u.full_name)) end)) v(key) where u.id=" + userId + " and v.key is not null";
    }

    public static String predicate(String alias, String userId) {
        return "exists (select 1 from (select cast(" + userId + " as bigint) as id) viewer where "
                + predicate(alias,"viewer.id","viewer.id") + ")";
    }

    // Preserve the two positional bindings used by existing bulk, page and export queries.
    public static String predicate(String a, String explicitId, String mappedId) {
        return "(array['ip:'||lower(" + a + ".ip_address),'app:'||lower(" + a + ".application_name)]"
                + " && array(select key from user_scope s cross join lateral (values ('ip:'||lower(s.ip_address)),"
                + " ('app:'||lower(s.application_name))) v(key) where s.user_id=" + explicitId + " and key is not null)"
                + " or array[lower(trim(" + a + ".owner_email)),lower(trim(" + a + ".cm5)),lower(trim(" + a + ".cm6))]"
                + " && array(" + aliases(mappedId) + "))";
    }
}
