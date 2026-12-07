package com.forgeflow.cutting;

import com.forgeflow.algorithms.CuttingStrategy;
import com.forgeflow.algorithms.GreedyCutting;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CuttingController {
    private final CuttingStrategy strategy = new GreedyCutting();

    @PostMapping(value = "/api/v1/cutting-plans/generate", consumes = MediaType.APPLICATION_JSON_VALUE)
    CuttingStrategy.Plan generate(@Valid @RequestBody PlanRequest request) {
        return strategy.plan(request.stockLengthMm(), request.kerfMm(), request.demands());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    CuttingError invalidInput(IllegalArgumentException input) {
        return new CuttingError("INVALID_CUTTING_INPUT", input.getMessage());
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    CuttingError invalidRequestBody() {
        return new CuttingError("INVALID_CUTTING_INPUT", "Enter stock, kerf and piece quantities as whole numbers.");
    }

    record PlanRequest(@NotNull Integer stockLengthMm, @NotNull Integer kerfMm,
                       @NotNull List<CuttingStrategy.Demand> demands) {}

    record CuttingError(String code, String message) {}
}
