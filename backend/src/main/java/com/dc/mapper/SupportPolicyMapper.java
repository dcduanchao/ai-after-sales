package com.dc.mapper;

import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface SupportPolicyMapper {
    record Version(long id, String storeName, String title, String versionCode, LocalDate effectiveFrom) { }
    record Clause(String topicCode, String sectionCode, String keywords, String body) { }

    @Select("""
            SELECT v.id, s.name AS store_name, v.title, v.version_code, v.effective_from
            FROM support_policy_version v JOIN store s ON s.id=v.store_id
            WHERE v.store_id=#{store} AND v.published=TRUE AND v.effective_from <= #{asOf}
            ORDER BY v.effective_from DESC, v.id DESC LIMIT 2
            """)
    List<Version> eligibleVersions(@Param("store") long store, @Param("asOf") LocalDate asOf);

    @Select("""
            SELECT c.topic_code, c.section_code, c.keywords, c.body
            FROM support_policy_clause c JOIN support_policy_version v ON v.id=c.version_id
            WHERE v.store_id=#{store} AND v.id=#{version}
            ORDER BY c.id LIMIT 129
            """)
    List<Clause> clauses(@Param("store") long store, @Param("version") long version);
}
