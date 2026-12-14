package com.fashionstore.backend.service;

import com.fashionstore.backend.dto.response.InventoryResponse;
import com.fashionstore.backend.dto.response.PageResponse;
import com.fashionstore.backend.entity.Account;
import com.fashionstore.backend.entity.Branch;
import com.fashionstore.backend.entity.Employee;
import com.fashionstore.backend.entity.Inventory;
import com.fashionstore.backend.enums.Role;
import com.fashionstore.backend.exception.AppException;
import com.fashionstore.backend.exception.ErrorCode;
import com.fashionstore.backend.mapper.InventoryMapper;
import com.fashionstore.backend.repository.AccountRepository;
import com.fashionstore.backend.repository.BranchRepository;
import com.fashionstore.backend.repository.EmployeeRepository;
import com.fashionstore.backend.repository.InventoryRepository;
import com.fashionstore.backend.repository.ProductRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InventoryServiceTest {

    @Mock
    InventoryRepository inventoryRepository;

    @Mock
    AccountRepository accountRepository;

    @Mock
    EmployeeRepository employeeRepository;

    @Mock
    BranchRepository branchRepository;

    @Mock
    ProductRepository productRepository;

    InventoryMapper inventoryMapper = Mappers.getMapper(InventoryMapper.class);

    InventoryService inventoryService;

    Account adminAccount;
    Account staffAccount;
    Employee adminEmployee;
    Employee staffEmployee;
    Branch branchQ1;

    @BeforeEach
    void setUp() {
        inventoryService = new InventoryService(
                inventoryRepository,
                inventoryMapper,
                accountRepository,
                employeeRepository,
                branchRepository,
                productRepository);

        adminAccount = Account.builder()
                .accountId(1).username("admin").employeeId("NV00000010").role(Role.ADMIN).active(true).build();
        adminEmployee = Employee.builder()
                .employeeId("NV00000010").branchId("CN0").fullName("Admin").active(true).build();

        staffAccount = Account.builder()
                .accountId(2).username("staff.q1").employeeId("NV00000001").role(Role.STAFF).active(true).build();
        staffEmployee = Employee.builder()
                .employeeId("NV00000001").branchId("CN1").fullName("Staff Q1").active(true).build();

        branchQ1 = Branch.builder().branchId("CN1").branchName("Store Quận 1").active(true).build();
    }

    @Test
    void getBranch_asAdminWithCentralBranchCN0_returnsBranchInventory() {
        Inventory item = Inventory.builder()
                .branchId("CN1").productId("SP001").quantity(10).minimumStock(5)
                .updatedAt(LocalDateTime.now()).build();

        when(accountRepository.findByUsername("admin")).thenReturn(Optional.of(adminAccount));
        when(branchRepository.findById("CN1")).thenReturn(Optional.of(branchQ1));
        when(inventoryRepository.findAllByBranchId("CN1", PageRequest.of(0, 20)))
                .thenReturn(new PageImpl<>(List.of(item)));

        PageResponse<InventoryResponse> res = inventoryService.getBranch("admin", "CN1", PageRequest.of(0, 20));

        assertEquals(1, res.getContent().size());
        assertEquals("CN1", res.getContent().get(0).branchId());
        assertEquals("SP001", res.getContent().get(0).productId());
        verify(employeeRepository, never()).findById("NV00000010");
    }

    @Test
    void getCurrentBranch_asAdminWithCentralBranchCN0_returnsAllInventory() {
        Inventory item = Inventory.builder()
                .branchId("CN1").productId("SP001").quantity(10).minimumStock(5)
                .updatedAt(LocalDateTime.now()).build();

        when(accountRepository.findByUsername("admin")).thenReturn(Optional.of(adminAccount));
        when(employeeRepository.findById("NV00000010")).thenReturn(Optional.of(adminEmployee));
        when(inventoryRepository.findAll(PageRequest.of(0, 20)))
                .thenReturn(new PageImpl<>(List.of(item)));

        PageResponse<InventoryResponse> res = inventoryService.getCurrentBranch("admin", PageRequest.of(0, 20));

        assertEquals(1, res.getContent().size());
        verify(inventoryRepository).findAll(PageRequest.of(0, 20));
    }

    @Test
    void getBranch_asStaffDifferentBranch_throwsAccessDenied() {
        Branch branchQ7 = Branch.builder().branchId("CN2").branchName("Store Quận 7").active(true).build();
        when(accountRepository.findByUsername("staff.q1")).thenReturn(Optional.of(staffAccount));
        when(branchRepository.findById("CN2")).thenReturn(Optional.of(branchQ7));
        when(employeeRepository.findById("NV00000001")).thenReturn(Optional.of(staffEmployee));
        when(branchRepository.findById("CN1")).thenReturn(Optional.of(branchQ1));

        AppException ex = assertThrows(AppException.class,
                () -> inventoryService.getBranch("staff.q1", "CN2", PageRequest.of(0, 20)));
        assertEquals(ErrorCode.ACCESS_DENIED, ex.getErrorCode());
    }
}
