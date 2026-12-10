package com.dc.mapper;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.*;

public interface SupportChatMapper {
    record Conversation(long id, long customerId, String mode, Long storeId, Long staffId, String handoffKey,
                        boolean aiActive) { }
    record Message(long id, String speaker, String content, Instant createdAt, String handoffKey) { }
    record StoreOption(long id, String name) { }
    record QueueItem(long id, long storeId, String storeName, String mode, boolean assignedToMe, String handoffKey) { }

    String CONVERSATION = "SELECT id,customer_id,mode,store_id,staff_id,handoff_key,COALESCE(ai_until > UTC_TIMESTAMP(6),0) AS ai_active FROM support_conversation";

    @Insert("""
            INSERT INTO support_conversation(customer_id) VALUES(#{customer})
            ON DUPLICATE KEY UPDATE customer_id=customer_id
            """)
    void ensure(@Param("customer") long customer);

    @Select(CONVERSATION + " WHERE customer_id=#{customer}")
    Conversation byCustomer(@Param("customer") long customer);

    @Select(CONVERSATION + " WHERE customer_id=#{customer} FOR UPDATE")
    Conversation lockCustomer(@Param("customer") long customer);

    @Select(CONVERSATION + " WHERE id=#{id} FOR UPDATE")
    Conversation lockById(@Param("id") long id);

    @Select(CONVERSATION + " WHERE id=#{id}")
    Conversation byId(@Param("id") long id);

    @Update("UPDATE support_conversation SET ai_lease=#{lease},ai_until=DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 3 MINUTE) WHERE id=#{id}")
    void lease(@Param("id") long id, @Param("lease") String lease);

    @Update("UPDATE support_conversation SET ai_lease=NULL,ai_until=NULL WHERE id=#{id} AND ai_lease=#{lease}")
    int release(@Param("id") long id, @Param("lease") String lease);

    @Update("""
            UPDATE support_conversation SET ai_lease=NULL,ai_until=NULL
            WHERE id=#{id} AND mode='AI' AND ai_lease=#{lease} AND ai_until > UTC_TIMESTAMP(6)
            """)
    int releaseCompleted(@Param("id") long id, @Param("lease") String lease);

    @Update("""
            UPDATE support_conversation SET mode='WAITING',store_id=#{store},staff_id=NULL,handoff_key=#{key},
                ai_lease=NULL,ai_until=NULL WHERE id=#{id}
            """)
    void handoff(@Param("id") long id, @Param("store") long store, @Param("key") String key);

    @Update("UPDATE support_conversation SET mode='HUMAN',staff_id=#{staff} WHERE id=#{id}")
    void claim(@Param("id") long id, @Param("staff") long staff);

    @Update("UPDATE support_conversation SET mode='AI',store_id=NULL,staff_id=NULL,handoff_key=NULL WHERE id=#{id}")
    void resumeAi(@Param("id") long id);

    @Insert("""
            INSERT INTO support_message(conversation_id,handoff_key,speaker,content)
            VALUES(#{id},#{key,jdbcType=VARCHAR},#{speaker},#{content})
            """)
    void append(@Param("id") long id, @Param("key") String key, @Param("speaker") String speaker, @Param("content") String content);

    @Select("""
            <script>
            SELECT id,speaker,content,created_at,handoff_key FROM support_message WHERE conversation_id=#{id}
            <if test="key != null">AND handoff_key=#{key}</if>
            <if test="before != null">AND id &lt; #{before}</if>
            ORDER BY id DESC LIMIT 51
            </script>
            """)
    List<Message> recent(@Param("id") long id, @Param("key") String key, @Param("before") Long before);

    @Select("""
            SELECT DISTINCT s.id,s.name FROM store s JOIN sales_order o ON o.store_id=s.id
            WHERE o.buyer_id=#{customer} ORDER BY s.id
            """)
    List<StoreOption> stores(@Param("customer") long customer);

    @Select("""
            SELECT c.id,c.store_id,s.name,c.mode,COALESCE(c.staff_id=#{staff},0),c.handoff_key
            FROM support_conversation c JOIN store s ON s.id=c.store_id
            WHERE (c.mode='WAITING' OR (c.mode='HUMAN' AND c.staff_id=#{staff}))
              AND EXISTS (SELECT 1 FROM user_store_role r WHERE r.user_id=#{staff}
                AND r.store_id=c.store_id AND r.role_name='STAFF')
            ORDER BY c.updated_at,c.id LIMIT 50
            """)
    List<QueueItem> queue(@Param("staff") long staff);
}
