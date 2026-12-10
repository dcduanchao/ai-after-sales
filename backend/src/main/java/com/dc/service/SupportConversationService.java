package com.dc.service;

import com.dc.common.ApiProblem;
import com.dc.dto.CurrentUser;
import com.dc.mapper.SupportChatMapper;
import com.dc.mapper.SupportChatMapper.Conversation;
import com.dc.mapper.SupportChatMapper.Message;
import com.dc.mapper.SupportChatMapper.QueueItem;
import com.dc.mapper.SupportChatMapper.StoreOption;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SupportConversationService {
    public record History(String mode, String handoffKey, List<Message> messages, Long before) { }
    public record Lease(long id, String token) { }
    private final SupportChatMapper chat;
    private final ActorService actors;

    public SupportConversationService(SupportChatMapper chat, ActorService actors) {
        this.chat = chat;
        this.actors = actors;
    }

    @Transactional(readOnly = true)
    public History customerHistory(CurrentUser user, Long before) {
        Conversation row = chat.byCustomer(user.id());
        return row == null ? new History("AI", null, List.of(), null) : history(row, null, before);
    }

    @Transactional(readOnly = true)
    public List<StoreOption> stores(CurrentUser user) {
        return chat.stores(user.id());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Lease beginAi(CurrentUser user, String message) {
        Conversation row = lockCustomer(user.id());
        if (!"AI".equals(row.mode())) throw ApiProblem.conflict("HUMAN_ACTIVE", "本会话已转人工，请在人工会话里发送消息");
        ensureNoAi(row);
        String token = UUID.randomUUID().toString();
        chat.lease(row.id(), token);
        chat.append(row.id(), null, "USER", message);
        return new Lease(row.id(), token);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void completeAi(Lease lease, String answer) {
        // The conditional update fences any outdated worker. The row lock lasts until the answer is committed.
        if (chat.releaseCompleted(lease.id(), lease.token()) != 1) {
            throw ApiProblem.conflict("CHAT_CHANGED", "会话已经切换，请刷新后重试");
        }
        if (answer != null && !answer.isBlank()) chat.append(lease.id(), null, "AI", answer);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void abortAi(Lease lease) {
        chat.release(lease.id(), lease.token());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void handoff(CurrentUser user, long store, String message) {
        if (chat.stores(user.id()).stream().noneMatch(option -> option.id() == store)) throw ApiProblem.missing();
        Conversation row = lockCustomer(user.id());
        if (!"AI".equals(row.mode())) throw ApiProblem.conflict("HUMAN_ACTIVE", "已在人工会话中");
        ensureNoAi(row);
        String key = UUID.randomUUID().toString();
        chat.handoff(row.id(), store, key);
        chat.append(row.id(), key, "USER", message);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void customerMessage(CurrentUser user, String key, String message) {
        Conversation row = lockCustomer(user.id());
        if ("AI".equals(row.mode())) throw ApiProblem.conflict("HUMAN_NOT_ACTIVE", "人工会话已经结束");
        expectHandoff(row, key);
        chat.append(row.id(), row.handoffKey(), "USER", message);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void returnToAi(CurrentUser user, String key) {
        Conversation row = lockCustomer(user.id());
        expectHandoff(row, key);
        chat.resumeAi(row.id());
    }

    @Transactional(readOnly = true)
    public List<QueueItem> queue(CurrentUser staff) {
        return chat.queue(staff.id());
    }

    @Transactional(readOnly = true)
    public History staffHistory(CurrentUser staff, long id, String key, Long before) {
        Conversation row = scopedStaff(staff, chat.byId(id));
        expectHandoff(row, key);
        if (row.staffId() != null && row.staffId() != staff.id()) throw ApiProblem.missing();
        return history(row, row.handoffKey(), before);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void claim(CurrentUser staff, long id, String key) {
        Conversation row = scopedStaff(staff, chat.lockById(id));
        expectHandoff(row, key);
        if (row.staffId() != null && row.staffId() != staff.id()) {
            throw ApiProblem.conflict("CHAT_ASSIGNED", "其他坐席已接管");
        }
        if ("WAITING".equals(row.mode())) chat.claim(id, staff.id());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void reply(CurrentUser staff, long id, String key, String message) {
        Conversation row = assignedStaff(staff, id, key);
        chat.append(id, row.handoffKey(), "STAFF", message);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void resolve(CurrentUser staff, long id, String key) {
        assignedStaff(staff, id, key);
        chat.resumeAi(id);
    }

    private Conversation lockCustomer(long id) {
        chat.ensure(id);
        return chat.lockCustomer(id);
    }

    private void ensureNoAi(Conversation row) {
        if (row.aiActive()) {
            throw ApiProblem.conflict("CHAT_BUSY", "智能客服正在回复，请先停止或等回复结束");
        }
    }

    private Conversation scopedStaff(CurrentUser staff, Conversation row) {
        if (row == null || row.storeId() == null || row.handoffKey() == null ||
                !actors.hasStoreRole(staff.id(), row.storeId(), "STAFF")) throw ApiProblem.missing();
        return row;
    }

    private Conversation assignedStaff(CurrentUser staff, long id, String key) {
        Conversation row = scopedStaff(staff, chat.lockById(id));
        expectHandoff(row, key);
        if (!"HUMAN".equals(row.mode()) || row.staffId() == null || row.staffId() != staff.id()) {
            throw ApiProblem.conflict("CHAT_NOT_ASSIGNED", "请先接管本会话");
        }
        return row;
    }

    private static void expectHandoff(Conversation row, String key) {
        if (row.handoffKey() == null || !row.handoffKey().equals(key)) {
            throw ApiProblem.conflict("CHAT_CHANGED", "人工会话已结束或已切换，请刷新");
        }
    }

    private History history(Conversation row, String key, Long before) {
        List<Message> messages = chat.recent(row.id(), key, before);
        Long next = messages.size() > 50 ? messages.get(49).id() : null;
        return new History(row.mode(), row.handoffKey(), List.copyOf(messages.subList(0, Math.min(messages.size(), 50)).reversed()), next);
    }
}
