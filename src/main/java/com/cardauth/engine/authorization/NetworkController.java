package com.cardauth.engine.authorization;

import com.cardauth.engine.authorization.ClearingService.ClearingResponse;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Endpoints the card network calls. See docs/api.md. */
@RestController
@RequestMapping("/network/authorizations")
public class NetworkController {

    private final AuthorizationService authorizations;
    private final ClearingService clearing;

    public NetworkController(AuthorizationService authorizations, ClearingService clearing) {
        this.authorizations = authorizations;
        this.clearing = clearing;
    }

    public record CaptureRequest(
            @NotBlank @Size(max = 100) String networkCaptureId,
            @Positive long amountMinor,
            @JsonProperty("is_final") Boolean finalCapture) {
    }

    public record RefundRequest(
            @NotBlank @Size(max = 100) String networkRefundId,
            @Positive long amountMinor) {
    }

    /** The hot path. Always 200 for a decision: a decline is a normal answer, not an error. */
    @PostMapping
    public AuthorizationResponse authorize(@Valid @RequestBody AuthorizationRequest request) {
        return authorizations.authorize(request);
    }

    @PostMapping("/{id}/captures")
    @ResponseStatus(HttpStatus.CREATED)
    public ClearingResponse capture(@PathVariable UUID id, @Valid @RequestBody CaptureRequest request) {
        boolean isFinal = request.finalCapture() == null || request.finalCapture(); // final unless told otherwise
        return clearing.capture(id, request.networkCaptureId(), request.amountMinor(), isFinal);
    }

    @PostMapping("/{id}/reversals")
    public ClearingResponse reverse(@PathVariable UUID id) {
        return clearing.reverse(id);
    }

    @PostMapping("/{id}/refunds")
    @ResponseStatus(HttpStatus.CREATED)
    public ClearingResponse refund(@PathVariable UUID id, @Valid @RequestBody RefundRequest request) {
        return clearing.refund(id, request.networkRefundId(), request.amountMinor());
    }
}
