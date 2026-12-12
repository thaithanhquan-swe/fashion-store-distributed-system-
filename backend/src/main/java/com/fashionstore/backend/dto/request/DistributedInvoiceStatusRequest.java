package com.fashionstore.backend.dto.request;

import jakarta.validation.constraints.NotBlank;

public record DistributedInvoiceStatusRequest(
        @NotBlank(message = "Trạng thái hóa đơn không được để trống") String status) {
}
