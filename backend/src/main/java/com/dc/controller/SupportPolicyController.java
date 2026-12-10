package com.dc.controller;

import com.dc.dto.CurrentUser;
import com.dc.security.RequireRole;
import com.dc.service.SupportPolicyService;
import com.dc.service.SupportPolicyService.Answer;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/assistant/policies")
@RequireRole("CUSTOMER")
public class SupportPolicyController {
    public record Question(@Positive long storeId, @NotBlank @Size(max = 1000) String question) { }

    private final SupportPolicyService policies;

    public SupportPolicyController(SupportPolicyService policies) {
        this.policies = policies;
    }

    @PostMapping("/ask")
    ResponseEntity<Answer> ask(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user,
                               @Valid @RequestBody Question request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(policies.ask(user, request.storeId(), request.question().strip()));
    }
}
