package vn.rikkei.cinemabox.customer;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.cinemabox.common.BadRequestException;
import vn.rikkei.cinemabox.common.ConflictException;
import vn.rikkei.cinemabox.common.PageResponse;
import vn.rikkei.cinemabox.common.ResourceNotFoundException;

@Service
@Transactional(readOnly = true)
public class CustomerService {

    public static final int MAX_PAGE_SIZE = 20;

    /** Mới nhất trước; trùng createdAt thì id lớn hơn trước để thứ tự ổn định. */
    private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final CustomerRepository customerRepository;

    public CustomerService(CustomerRepository customerRepository) {
        this.customerRepository = customerRepository;
    }

    @Transactional
    public CustomerResponse create(CreateCustomerRequest req) {
        String email = req.email().trim();
        if (customerRepository.existsByEmail(email)) {
            throw new ConflictException("Email đã tồn tại: " + email);
        }
        Customer c = new Customer();
        c.setFullName(req.fullName().trim());
        c.setEmail(email);
        c.setPhone(req.phone());
        c.setMemberLevel(req.memberLevel() == null
                ? MemberLevel.STANDARD.name()
                : MemberLevel.valueOf(req.memberLevel()).name());
        c.setCreatedAt(LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS));
        try {
            // flush ngay để vi phạm UNIQUE(email) (hai request cùng lúc) lộ ra tại đây.
            return CustomerResponse.from(customerRepository.saveAndFlush(c));
        } catch (DataIntegrityViolationException ex) {
            throw new ConflictException("Email đã tồn tại: " + email);
        }
    }

    public CustomerResponse getById(Long id) {
        return customerRepository.findById(id)
                .map(CustomerResponse::from)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy khách hàng id=" + id));
    }

    public PageResponse<CustomerResponse> list(int page, int size) {
        if (page < 0) {
            throw new BadRequestException("page phải >= 0");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new BadRequestException("size phải trong khoảng 1.." + MAX_PAGE_SIZE);
        }
        return PageResponse.from(customerRepository.findAll(PageRequest.of(page, size, NEWEST_FIRST))
                .map(CustomerResponse::from));
    }
}
