package com.fashionstore.backend.dto.response;

import java.time.LocalDateTime;
import java.util.List;

public record FragmentationCheckResponse(
        LocalDateTime checkedAt,
        String productId,
        String productName,
        boolean completenessOk,
        boolean disjointnessOk,
        boolean reconstructionOk,
        SiteFragmentSummary central,
        List<SiteFragmentSummary> sites,
        List<ProductStockAcrossSite> productStocks) {

    public record SiteFragmentSummary(
            String siteId,
            String name,
            String branchId,
            boolean reachable,
            int inventoryCount,
            int inventoryForeignCount,
            int invoiceCount,
            int invoiceForeignCount,
            int invoiceDetailCount,
            int invoiceDetailForeignCount,
            int employeeCount,
            int employeeForeignCount,
            int customerCount,
            int productCount,
            String error) {
    }

    public record ProductStockAcrossSite(
            String siteId,
            String name,
            String branchId,
            boolean reachable,
            Integer siteQuantity,
            Integer centralQuantity,
            boolean matched) {
    }
}
