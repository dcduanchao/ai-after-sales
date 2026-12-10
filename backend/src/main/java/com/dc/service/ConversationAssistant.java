package com.dc.service;

import com.dc.common.ApiProblem;
import com.dc.dto.CurrentUser;
import com.dc.service.AssistantService.StreamEvent;
import com.dc.service.SupportConversationService.Lease;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@Service
public class ConversationAssistant {
    private static final Logger LOG = LoggerFactory.getLogger(ConversationAssistant.class);
    private static final Duration MAX_TURN_TIME = Duration.ofSeconds(135);
    private final SupportConversationService conversations;
    private final AssistantService assistant;

    public ConversationAssistant(SupportConversationService conversations, AssistantService assistant) {
        this.conversations = conversations;
        this.assistant = assistant;
    }

    public String answer(CurrentUser user, String message) {
        Lease lease = conversations.beginAi(user, message);
        try {
            String result = Mono.fromCallable(() -> assistant.answer(user, message))
                    .subscribeOn(Schedulers.boundedElastic())
                    .timeout(MAX_TURN_TIME, Mono.error(AssistantService.timedOut())).block();
            conversations.completeAi(lease, result);
            return result;
        } finally {
            conversations.abortAi(lease);
        }
    }

    public Flux<StreamEvent> stream(CurrentUser user, String message) {
        return Flux.defer(() -> {
            Lease lease = conversations.beginAi(user, message);
            AtomicBoolean released = new AtomicBoolean();
            StringBuilder finalText = new StringBuilder();
            return assistant.stream(user, message)
                    .takeUntilOther(Mono.delay(MAX_TURN_TIME).then(Mono.error(AssistantService.timedOut())))
                    .concatMap(event -> switch (event.type()) {
                        case "reset" -> {
                            finalText.setLength(0);
                            yield Mono.just(event);
                        }
                        case "delta" -> {
                            finalText.append(event.text());
                            yield Mono.just(event);
                        }
                        case "refund_confirmation" -> {
                            if (finalText.isEmpty()) finalText.append("已准备退款申请，请在当前页面核对确认。");
                            yield Mono.just(event);
                        }
                        case "done", "error" -> Mono.fromCallable(() -> {
                            if ("done".equals(event.type())) conversations.completeAi(lease, finalText.toString());
                            else conversations.abortAi(lease);
                            released.set(true);
                            return event;
                        }).subscribeOn(Schedulers.boundedElastic());
                        default -> Mono.just(event);
                    })
                    .doFinally(signal -> {
                        if (!released.get()) Schedulers.boundedElastic().schedule(() -> releaseSafely(lease));
                    });
        }).subscribeOn(Schedulers.boundedElastic())
                .onErrorResume(ApiProblem.class, error -> Flux.just(StreamEvent.error(error)))
                .onErrorResume(error -> {
                    LOG.warn("Chat turn failed: {}", error.getClass().getSimpleName());
                    return Flux.just(StreamEvent.error(new ApiProblem(HttpStatus.SERVICE_UNAVAILABLE,
                            "CHAT_UNAVAILABLE", "会话暂不可用，请稍后重试")));
                });
    }

    private void releaseSafely(Lease lease) {
        try {
            conversations.abortAi(lease);
        } catch (RuntimeException error) {
            LOG.warn("Chat lease cleanup failed: {}", error.getClass().getSimpleName());
        }
    }
}
