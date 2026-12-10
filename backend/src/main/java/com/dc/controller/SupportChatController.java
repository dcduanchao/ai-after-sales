package com.dc.controller;

import com.dc.dto.CurrentUser;
import com.dc.mapper.SupportChatMapper.QueueItem;
import com.dc.mapper.SupportChatMapper.StoreOption;
import com.dc.security.RequireRole;
import com.dc.service.SupportConversationService;
import com.dc.service.SupportConversationService.History;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class SupportChatController {
    public record Text(@NotBlank @Size(max = 36) String handoffKey, @NotBlank @Size(max = 1000) String message) { }
    public record HandoffKey(@NotBlank @Size(max = 36) String handoffKey) { }
    public record Handoff(@Positive long storeId, @NotBlank @Size(max = 1000) String message) { }

    private final SupportConversationService chats;

    public SupportChatController(SupportConversationService chats) {
        this.chats = chats;
    }

    @RequireRole("CUSTOMER")
    @GetMapping("/assistant/conversation")
    ResponseEntity<History> history(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user,
                                    @RequestParam(required = false) Long before) {
        return privateReply(chats.customerHistory(user, before));
    }

    @RequireRole("CUSTOMER")
    @GetMapping("/assistant/conversation/stores")
    ResponseEntity<List<StoreOption>> stores(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user) {
        return privateReply(chats.stores(user));
    }

    @RequireRole("CUSTOMER")
    @PostMapping("/assistant/conversation/handoff")
    ResponseEntity<Void> handoff(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @Valid @RequestBody Handoff request) {
        chats.handoff(user, request.storeId(), request.message().strip());
        return ResponseEntity.noContent().build();
    }

    @RequireRole("CUSTOMER")
    @PostMapping("/assistant/conversation/messages")
    ResponseEntity<Void> message(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @Valid @RequestBody Text request) {
        chats.customerMessage(user, request.handoffKey(), request.message().strip());
        return ResponseEntity.noContent().build();
    }

    @RequireRole("CUSTOMER")
    @PostMapping("/assistant/conversation/resume")
    ResponseEntity<Void> resume(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @Valid @RequestBody HandoffKey request) {
        chats.returnToAi(user, request.handoffKey());
        return ResponseEntity.noContent().build();
    }

    @RequireRole("STAFF")
    @GetMapping("/staff/conversations")
    ResponseEntity<List<QueueItem>> queue(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user) {
        return privateReply(chats.queue(user));
    }

    @RequireRole("STAFF")
    @GetMapping("/staff/conversations/{id}/{key}")
    ResponseEntity<History> staffHistory(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @PathVariable long id, @PathVariable String key,
                                         @RequestParam(required = false) Long before) {
        return privateReply(chats.staffHistory(user, id, key, before));
    }

    @RequireRole("STAFF")
    @PostMapping("/staff/conversations/{id}/{key}/claim")
    ResponseEntity<Void> claim(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @PathVariable long id, @PathVariable String key) {
        chats.claim(user, id, key);
        return ResponseEntity.noContent().build();
    }

    @RequireRole("STAFF")
    @PostMapping("/staff/conversations/{id}/{key}/messages")
    ResponseEntity<Void> reply(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @PathVariable long id, @PathVariable String key,
                               @Valid @RequestBody Text request) {
        chats.reply(user, id, key, request.message().strip());
        return ResponseEntity.noContent().build();
    }

    @RequireRole("STAFF")
    @PostMapping("/staff/conversations/{id}/{key}/resolve")
    ResponseEntity<Void> resolve(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @PathVariable long id, @PathVariable String key) {
        chats.resolve(user, id, key);
        return ResponseEntity.noContent().build();
    }

    private static <T> ResponseEntity<T> privateReply(T data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(data);
    }
}
