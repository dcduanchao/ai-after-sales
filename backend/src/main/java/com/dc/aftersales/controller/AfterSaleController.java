package com.dc.aftersales.controller;

import com.dc.aftersales.common.ApiProblem;
import com.dc.aftersales.dto.AfterSaleCaseView;
import com.dc.aftersales.dto.CurrentUser;
import com.dc.aftersales.dto.RefundEligibility;
import com.dc.aftersales.security.RequireRole;
import com.dc.aftersales.service.AfterSaleService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class AfterSaleController {
    private static final Set<String> STATUSES = Set.of("SUBMITTED","REFUND_PENDING","REFUNDED","REJECTED","REFUND_REVIEW");
    public record EligibilityRequest(@NotNull @Positive Long orderItemId) { }
    public record Submit(@NotNull @Positive Long orderItemId, @NotBlank @Size(max = 50) String reasonCode,
            @Size(max = 1000) String remark) { }
    public record Decision(@NotBlank String decision, @NotNull @PositiveOrZero Long expectedVersion,
            @Size(max = 500) String reason) { }
    private final AfterSaleService service;
    public AfterSaleController(AfterSaleService service) { this.service = service; }

    @RequireRole("CUSTOMER")
    @PostMapping("/after-sales/eligibility")
    RefundEligibility eligibility(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @Valid @RequestBody EligibilityRequest request) {
        return service.eligibility(user.username(), request.orderItemId());
    }

    @RequireRole("CUSTOMER")
    @PostMapping("/after-sales")
    @ResponseStatus(HttpStatus.CREATED)
    AfterSaleCaseView submit(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @Valid @RequestBody Submit request,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        return service.submit(user.username(), request.orderItemId(), request.reasonCode(), request.remark(), key);
    }

    @RequireRole("CUSTOMER")
    @GetMapping("/after-sales/{id}")
    AfterSaleCaseView find(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @PathVariable long id) {
        return service.findMine(user.username(), id);
    }

    @RequireRole("CUSTOMER")
    @GetMapping("/after-sales")
    List<AfterSaleCaseView> mine(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "25") int limit) {
        pagination(offset, limit);
        return service.listMine(user.username(), offset, limit);
    }

    @RequireRole("STAFF")
    @GetMapping("/staff/after-sales")
    List<AfterSaleCaseView> staff(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int offset, @RequestParam(defaultValue = "25") int limit) {
        pagination(offset, limit);
        if (status != null && !STATUSES.contains(status)) throw ApiProblem.invalid("工单状态无效");
        return service.listStaff(user.username(), status, offset, limit);
    }

    @RequireRole("STAFF")
    @PostMapping("/staff/after-sales/{id}/decision")
    AfterSaleCaseView decide(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @PathVariable long id, @Valid @RequestBody Decision decision) {
        return service.decide(user.username(), id, decision.decision(), decision.expectedVersion(), decision.reason());
    }

    private static void pagination(int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100) throw ApiProblem.invalid("分页参数无效");
    }
}
