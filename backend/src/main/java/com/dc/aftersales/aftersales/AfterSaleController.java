package com.dc.aftersales.aftersales;

import com.dc.aftersales.common.ApiProblem;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.security.Principal;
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

    @PostMapping("/after-sales/eligibility")
    AfterSaleService.Eligibility eligibility(Principal principal, @Valid @RequestBody EligibilityRequest request) {
        return service.eligibility(principal.getName(), request.orderItemId());
    }

    @PostMapping("/after-sales")
    @ResponseStatus(HttpStatus.CREATED)
    AfterSaleService.CaseView submit(Principal principal, @Valid @RequestBody Submit request,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        return service.submit(principal.getName(), request.orderItemId(), request.reasonCode(), request.remark(), key);
    }

    @GetMapping("/after-sales/{id}")
    AfterSaleService.CaseView find(Principal principal, @PathVariable long id) {
        return service.findMine(principal.getName(), id);
    }

    @GetMapping("/after-sales")
    List<AfterSaleService.CaseView> mine(Principal principal, @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "25") int limit) {
        pagination(offset, limit);
        return service.listMine(principal.getName(), offset, limit);
    }

    @GetMapping("/staff/after-sales")
    List<AfterSaleService.CaseView> staff(Principal principal, @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int offset, @RequestParam(defaultValue = "25") int limit) {
        pagination(offset, limit);
        if (status != null && !STATUSES.contains(status)) throw ApiProblem.invalid("工单状态无效");
        return service.listStaff(principal.getName(), status, offset, limit);
    }

    @PostMapping("/staff/after-sales/{id}/decision")
    AfterSaleService.CaseView decide(Principal principal, @PathVariable long id, @Valid @RequestBody Decision decision) {
        return service.decide(principal.getName(), id, decision.decision(), decision.expectedVersion(), decision.reason());
    }

    private static void pagination(int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100) throw ApiProblem.invalid("分页参数无效");
    }
}
