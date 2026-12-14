package com.fashionstore.backend.dto.response;

import java.util.List;

public record LoginSiteAccountsResponse(
        String branchId,
        String branchName,
        List<AccountOption> accounts) {

    public record AccountOption(
            String username,
            String fullName,
            String role) {
    }
}
