package com.dc.aftersales.controller;

import com.dc.aftersales.dto.CurrentUser;
import com.dc.aftersales.security.RequireRole;
import com.dc.aftersales.service.AssistantService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/assistant")
@RequireRole("CUSTOMER")
public class AssistantController {
    public record Question(@NotBlank @Size(max = 1000) String message) { }
    public record Answer(String answer) { }

    private final AssistantService assistant;

    public AssistantController(AssistantService assistant) {
        this.assistant = assistant;
    }

    @PostMapping("/chat")
    ResponseEntity<Answer> chat(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user,
            @Valid @RequestBody Question request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Answer(assistant.answer(user, request.message().strip())));
    }
}
