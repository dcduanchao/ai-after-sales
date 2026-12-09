package com.dc.config;

import java.util.List;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.ai.session.compaction.ChatModelSummarizer;
import org.springframework.ai.session.compaction.CompositeCompactionTrigger;
import org.springframework.ai.session.compaction.TokenCountTrigger;
import org.springframework.ai.session.compaction.TurnCountTrigger;
import org.springframework.ai.session.compaction.WindowCompactionStrategy;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ChatMemoryConfig {
    @Bean
    public List<Advisor> sessionAdvisors(ObjectProvider<SessionService> sessions, ObjectProvider<ChatModel> models) {
        ChatModel model = models.getIfAvailable();
        SessionService session = sessions.getIfAvailable();
        if (model == null || session == null) return List.of();
        return SessionAdvisors.builder(session)
                .compaction(
                        CompositeCompactionTrigger.anyOf(new TurnCountTrigger(20),
                                TokenCountTrigger.builder().threshold(8000).build()),
                        WindowCompactionStrategy.builder()
                                .lastTurns(2)
                                .summarizer(ChatModelSummarizer.builder(model).overlapSize(2).build())
                                .build())
                .asyncCompaction(true)
                .build();
    }
}
