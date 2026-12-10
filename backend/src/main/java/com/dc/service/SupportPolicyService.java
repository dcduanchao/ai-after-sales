package com.dc.service;

import com.dc.common.ApiProblem;
import com.dc.dto.CurrentUser;
import com.dc.mapper.SupportPolicyMapper;
import com.dc.mapper.SupportPolicyMapper.Clause;
import com.dc.mapper.SupportPolicyMapper.Version;
import com.dc.service.SupportConversationService.Lease;
import java.text.Normalizer;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SupportPolicyService {
    public record Citation(String storeName, String title, String version, LocalDate effectiveFrom,
                           String section, String excerpt) { }

    public record Answer(String outcome, String answer, List<Citation> citations) { }

    private static final int MAX_CLAUSES = 128;
    private static final int MAX_CITATIONS = 4;
    private final SupportPolicyMapper policies;
    private final SupportConversationService conversations;
    private final Clock clock;

    public SupportPolicyService(SupportPolicyMapper policies, SupportConversationService conversations, Clock clock) {
        this.policies = policies;
        this.conversations = conversations;
        this.clock = clock;
    }

    // Read the version and its paragraphs from the same snapshot; publish or hand off atomically.
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public Answer ask(CurrentUser user, long store, String question) {
        if (conversations.stores(user).stream().noneMatch(option -> option.id() == store)) {
            throw ApiProblem.missing();
        }
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        List<Version> versions = policies.eligibleVersions(store, today);
        if (versions.isEmpty()) return handoff(user, store, question, "NO_POLICY", "未查到该店当前有效的政策");
        Version active = versions.getFirst();
        if (versions.size() > 1 && active.effectiveFrom().equals(versions.get(1).effectiveFrom())) {
            return handoff(user, store, question, "POLICY_CONFLICT", "该店有同日生效的多个政策版本");
        }
        List<Clause> clauses = policies.clauses(store, active.id());
        if (clauses.size() > MAX_CLAUSES) {
            return handoff(user, store, question, "POLICY_CONFLICT", "该店政策条款需要人工核对");
        }

        String query = normalize(question);
        Map<String, List<Clause>> byTopic = clauses.stream().collect(Collectors.groupingBy(
                Clause::topicCode, LinkedHashMap::new, Collectors.toList()));
        List<List<Clause>> matched = byTopic.values().stream()
                .filter(group -> group.stream().anyMatch(row -> matches(query, row.keywords())))
                .toList();
        if (matched.isEmpty()) {
            return handoff(user, store, question, "NO_POLICY", "当前版本没有能回答该问题的条款");
        }
        // Check the whole matched topic, even if the competing clauses use different synonyms.
        boolean conflict = matched.stream().anyMatch(group -> group.stream()
                .map(row -> row.body().strip()).distinct().count() > 1
                || group.stream().anyMatch(row -> row.body().isBlank()));
        if (conflict || matched.size() > MAX_CITATIONS) {
            return handoff(user, store, question, "POLICY_CONFLICT", "相关条款不能给出一致或明确的答复");
        }
        List<Citation> citations = matched.stream().map(List::getFirst)
                .map(row -> new Citation(active.storeName(), active.title(), active.versionCode(),
                        active.effectiveFrom(), row.sectionCode(), row.body()))
                .toList();
        String answer = "找到以下当前有效条款。是否符合某笔订单的退款资格，请另外查询订单。\n\n"
                + citations.stream().map(Citation::excerpt).collect(Collectors.joining("\n\n"));
        String references = citations.stream().map(SupportPolicyService::source)
                .collect(Collectors.joining("\n\n"));
        Lease lease = conversations.beginAi(user, question);
        conversations.completeAi(lease, answer + "\n\n来源：\n\n" + references);
        return new Answer("ANSWERED", answer, citations);
    }

    private Answer handoff(CurrentUser user, long store, String question, String code, String reason) {
        conversations.handoff(user, store, question);
        return new Answer(code, reason + "，已将本次问题转给该店人工客服。", List.of());
    }

    private static String source(Citation c) {
        return "%s · %s · %s · %s · 生效 %s".formatted(
                c.storeName(), c.title(), c.version(), c.section(), c.effectiveFrom());
    }

    private static boolean matches(String query, String keywords) {
        return Arrays.stream(keywords.split("\\|"))
                .map(SupportPolicyService::normalize)
                .filter(keyword -> keyword.codePointCount(0, keyword.length()) >= 2)
                .anyMatch(query::contains);
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
    }
}
