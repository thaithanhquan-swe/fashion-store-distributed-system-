package com.fashionstore.backend.service;

import com.fashionstore.backend.configuration.CustomJwtDecoder;
import com.fashionstore.backend.dto.response.LoginSiteAccountsResponse;
import com.fashionstore.backend.entity.Account;
import com.fashionstore.backend.entity.Branch;
import com.fashionstore.backend.entity.Employee;
import com.fashionstore.backend.enums.Role;
import com.fashionstore.backend.repository.AccountRepository;
import com.fashionstore.backend.repository.BranchRepository;
import com.fashionstore.backend.repository.EmployeeRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthenticationServiceTest {

    @Mock
    AccountRepository accountRepository;

    @Mock
    EmployeeRepository employeeRepository;

    @Mock
    BranchRepository branchRepository;

    @Mock
    PasswordEncoder passwordEncoder;

    @Mock
    JwtEncoder jwtEncoder;

    @Mock
    CustomJwtDecoder jwtDecoder;

    AuthenticationService authenticationService;

    @BeforeEach
    void setUp() {
        authenticationService = new AuthenticationService(
                accountRepository,
                employeeRepository,
                branchRepository,
                passwordEncoder,
                jwtEncoder,
                jwtDecoder,
                3600L,
                604800L);
    }

    @Test
    void getSiteAccounts_onSiteNode_returnsOnlyLocalBranchAccounts() {
        Branch siteQ1 = Branch.builder().branchId("CN1").branchName("Store Quận 1").active(true).build();
        Employee empManager = Employee.builder()
                .employeeId("NV00000003").branchId("CN1").fullName("Lê Văn Manager Q1").active(true).build();
        Employee empStaff = Employee.builder()
                .employeeId("NV00000001").branchId("CN1").fullName("Nguyễn Văn Staff Q1").active(true).build();
        Account accStaff = Account.builder()
                .accountId(1).employeeId("NV00000001").username("staff.q1").role(Role.STAFF).active(true).build();
        Account accManager = Account.builder()
                .accountId(3).employeeId("NV00000003").username("manager.q1").role(Role.MANAGER).active(true).build();

        when(branchRepository.findAllByActiveOrderByBranchIdAsc(true)).thenReturn(List.of(siteQ1));
        when(employeeRepository.findAll()).thenReturn(List.of(empManager, empStaff));
        when(accountRepository.findAll()).thenReturn(List.of(accStaff, accManager));

        List<LoginSiteAccountsResponse> res = authenticationService.getSiteAccounts();

        assertEquals(1, res.size());
        assertEquals("CN1", res.get(0).branchId());
        assertEquals("Store Quận 1", res.get(0).branchName());
        assertEquals(2, res.get(0).accounts().size());
        assertEquals("manager.q1", res.get(0).accounts().get(0).username());
        assertEquals("staff.q1", res.get(0).accounts().get(1).username());
    }
}
