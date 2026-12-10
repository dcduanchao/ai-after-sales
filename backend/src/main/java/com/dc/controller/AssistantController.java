package com.dc.controller;

import com.dc.dto.CurrentUser;
import com.dc.dto.AfterSaleCaseView;
import com.dc.security.RequireRole;
import com.dc.service.AssistantService;
import com.dc.service.ConversationAssistant;
import com.dc.service.AssistantRefundService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

@RestController
@RequestMapping("/api/v1/assistant")
@RequireRole("CUSTOMER")
public class AssistantController {
    public record Question(@NotBlank @Size(max = 1000) String message) { }
    public record Answer(String answer) { }

    public record RefundConfirmation(@NotBlank @Size(max = 2048) String confirmationToken,
                                     @NotBlank @Size(max = 50) String reasonCode, @Size(max = 1000) String remark) { }

    private final ConversationAssistant assistant;
    private final AssistantRefundService refunds;

    public AssistantController(ConversationAssistant assistant, AssistantRefundService refunds) {
        this.assistant = assistant;
        this.refunds = refunds;
    }

    @PostMapping("/chat")
    ResponseEntity<Answer> chat(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user,
                                @Valid @RequestBody Question request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Answer(assistant.answer(user, request.message().strip())));
    }

    @PostMapping("/refunds/confirm")
    ResponseEntity<AfterSaleCaseView> confirmRefund(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user,
                                                   @Valid @RequestBody RefundConfirmation request) {
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore())
                .body(refunds.confirm(user, request.confirmationToken(), request.reasonCode(), request.remark()));
    }

    @PostMapping(path = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    ResponseEntity<Flux<ServerSentEvent<AssistantService.StreamEvent>>> stream(
            @RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @Valid @RequestBody Question request) {
        Flux<ServerSentEvent<AssistantService.StreamEvent>> events = assistant.stream(user, request.message().strip())
                .map(event -> ServerSentEvent.builder(event).event(event.type()).build());
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM).cacheControl(CacheControl.noStore())
                .header("X-Accel-Buffering", "no").body(events);
    }
}
