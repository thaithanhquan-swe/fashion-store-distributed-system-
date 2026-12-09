package com.fashionstore.backend.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public record ConcurrencyDemoRequest(
        @NotBlank(message = "Vui lòng chọn chi nhánh") String branchId,
        @NotBlank(message = "Vui lòng chọn mã sản phẩm") String productId,
        @Min(value = 2, message = "Thời gian giữ khóa tối thiểu 2 giây") @Max(value = 10, message = "Thời gian giữ khóa tối đa 10 giây") Integer holdSeconds) {
}
