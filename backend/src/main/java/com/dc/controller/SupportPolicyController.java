package com.dc.controller;

import com.dc.dto.CurrentUser;
import com.dc.security.RequireRole;
import com.dc.service.SupportPolicyService;
import com.dc.service.PolicyRagService;
import com.dc.service.SupportPolicyService.Answer;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.ObjectProvider;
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

    private final PolicyRagService rag;

    public SupportPolicyController(SupportPolicyService policies, ObjectProvider<PolicyRagService> rag) {
        this.policies = policies;
        this.rag = rag.getIfAvailable();
    }

    @PostMapping("/ask")
    ResponseEntity<Answer> ask(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user,
                               @Valid @RequestBody Question request) {
        String question = request.question().strip();
        Answer answer = rag == null ? policies.ask(user, request.storeId(), question)
                : rag.ask(user, request.storeId(), question);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(answer);
    }
}
