package com.fashionstore.backend.service;

import com.fashionstore.backend.dto.request.CreateCustomerRequest;
import com.fashionstore.backend.dto.response.CustomerResponse;
import com.fashionstore.backend.entity.Account;
import com.fashionstore.backend.entity.Customer;
import com.fashionstore.backend.entity.Employee;
import com.fashionstore.backend.enums.Role;
import com.fashionstore.backend.mapper.CustomerInvoiceMapper;
import com.fashionstore.backend.mapper.CustomerMapper;
import com.fashionstore.backend.repository.AccountRepository;
import com.fashionstore.backend.repository.CustomerRepository;
import com.fashionstore.backend.repository.EmployeeRepository;
import com.fashionstore.backend.repository.InvoiceRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CustomerServiceTest {

    @Mock
    AccountRepository accountRepository;

    @Mock
    EmployeeRepository employeeRepository;

    @Mock
    CustomerRepository customerRepository;

    @Mock
    InvoiceRepository invoiceRepository;

    CustomerMapper customerMapper = Mappers.getMapper(CustomerMapper.class);
    CustomerInvoiceMapper customerInvoiceMapper = Mappers.getMapper(CustomerInvoiceMapper.class);

    CustomerService customerService;

    @BeforeEach
    void setUp() {
        customerService = new CustomerService(
                accountRepository,
                employeeRepository,
                customerRepository,
                invoiceRepository,
                customerMapper,
                customerInvoiceMapper);
    }

    @Test
    void create_withSiteStaff_usesSitePrefixedCustomerId() {
        Account staffQ7 = Account.builder()
                .accountId(4).username("staff.q7").employeeId("NV00000004").role(Role.STAFF).active(true).build();
        Employee empQ7 = Employee.builder()
                .employeeId("NV00000004").branchId("CN2").fullName("Staff Q7").active(true).build();
        Customer existing = Customer.builder().customerId("Q7-KH005").fullName("Old").build();

        when(accountRepository.findByUsername("staff.q7")).thenReturn(Optional.of(staffQ7));
        when(employeeRepository.findById("NV00000004")).thenReturn(Optional.of(empQ7));
        when(customerRepository.findAllByCustomerIdStartingWith("Q7-KH")).thenReturn(List.of(existing));
        when(customerRepository.existsByPhoneNumber("0909999888")).thenReturn(false);
        when(customerRepository.save(any(Customer.class))).thenAnswer(inv -> inv.getArgument(0));

        CustomerResponse res = customerService.create(
                "staff.q7",
                new CreateCustomerRequest("Nguyen Van Moi", "0909999888", "moi@email.com", "Q7"));

        assertEquals("Q7-KH006", res.customerId());
        assertEquals("Nguyen Van Moi", res.fullName());
    }
}
