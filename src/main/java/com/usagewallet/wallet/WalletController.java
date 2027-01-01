package com.usagewallet.wallet;

import java.util.UUID;

import com.usagewallet.idempotency.Idempotency;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/wallets")
class WalletController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final long MAX_AMOUNT = 1_000_000_000_000L;
    /** PostgreSQL text cannot hold a NUL character, and no control character belongs in these fields. */
    static final String NO_CONTROL_CHARACTERS = "\\P{Cntrl}*";

    record CreateWalletRequest(
            @NotBlank @Size(max = 255) @Pattern(regexp = NO_CONTROL_CHARACTERS) String customerId) {
    }

    record AmountRequest(@NotNull @Positive @Max(MAX_AMOUNT) Long amount) {
    }

    record AdjustmentRequest(
            @NotNull @Min(-MAX_AMOUNT) @Max(MAX_AMOUNT) Long amount,
            @NotBlank @Size(max = 500) @Pattern(regexp = NO_CONTROL_CHARACTERS) String reason,
            Long correctsEntryId) {
    }

    private final WalletService wallets;
    private final Idempotency idempotency;

    WalletController(WalletService wallets, Idempotency idempotency) {
        this.wallets = wallets;
        this.idempotency = idempotency;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    WalletResponse create(@Valid @RequestBody CreateWalletRequest request) {
        return wallets.create(request.customerId());
    }

    @GetMapping("/{walletId}")
    WalletResponse get(@PathVariable UUID walletId) {
        return wallets.get(walletId);
    }

    @PostMapping("/{walletId}/topups")
    @ResponseStatus(HttpStatus.CREATED)
    TransactionResponse topUp(@PathVariable UUID walletId, @RequestHeader(IDEMPOTENCY_KEY) String key,
            @Valid @RequestBody AmountRequest request) {
        return idempotency.once(walletId, key, "topup", request, TransactionResponse.class,
                () -> wallets.topUp(walletId, request.amount()));
    }

    @PostMapping("/{walletId}/charges")
    @ResponseStatus(HttpStatus.CREATED)
    TransactionResponse charge(@PathVariable UUID walletId, @RequestHeader(IDEMPOTENCY_KEY) String key,
            @Valid @RequestBody AmountRequest request) {
        return idempotency.once(walletId, key, "charge", request, TransactionResponse.class,
                () -> wallets.charge(walletId, request.amount()));
    }

    @PostMapping("/{walletId}/adjustments")
    @ResponseStatus(HttpStatus.CREATED)
    TransactionResponse adjust(@PathVariable UUID walletId, @RequestHeader(IDEMPOTENCY_KEY) String key,
            @Valid @RequestBody AdjustmentRequest request) {
        return idempotency.once(walletId, key, "adjustment", request, TransactionResponse.class,
                () -> wallets.adjust(walletId, request.amount(), request.reason(), request.correctsEntryId()));
    }

    /** Newest first. */
    @GetMapping("/{walletId}/transactions")
    HistoryResponse history(@PathVariable UUID walletId,
            @RequestParam(defaultValue = "" + Long.MAX_VALUE) @Positive long before,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit) {
        return wallets.history(walletId, before, limit);
    }
}
