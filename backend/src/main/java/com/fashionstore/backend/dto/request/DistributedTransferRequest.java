package com.fashionstore.backend.dto.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record DistributedTransferRequest(
        @NotBlank(message = "Vui lòng chọn chi nhánh nguồn") String fromBranchId,
        @NotBlank(message = "Vui lòng chọn chi nhánh đích") String toBranchId,
        @NotBlank(message = "Vui lòng chọn mã sản phẩm") String productId,
        @NotNull(message = "Vui lòng nhập số lượng chuyển") @Min(value = 1, message = "Số lượng chuyển phải lớn hơn 0") Integer quantity,
        boolean simulateRollback) {
}
