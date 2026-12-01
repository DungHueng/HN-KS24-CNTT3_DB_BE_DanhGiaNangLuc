package vn.rikkei.cinemabox.customer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class CustomerApiTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private CustomerRepository customerRepository;

    private static String uniqueEmail() {
        return "u" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    }

    private org.springframework.test.web.servlet.ResultActions postJson(String body) throws Exception {
        return mvc.perform(post("/api/customers").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    // ---------- A1: tạo ----------

    @Test
    void taoHopLe_khongGuiMemberLevel_macDinhStandard() throws Exception {
        String email = uniqueEmail();
        postJson("""
                {"fullName":"Trần Thị Thu","email":"%s","phone":"0912345678"}""".formatted(email))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.fullName").value("Trần Thị Thu"))
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.phone").value("0912345678"))
                .andExpect(jsonPath("$.memberLevel").value("STANDARD"))
                .andExpect(jsonPath("$.createdAt").isString());
        assertThat(customerRepository.existsByEmail(email)).isTrue();
    }

    @Test
    void taoHopLe_coMemberLevelGold_khongCoPhone() throws Exception {
        postJson("""
                {"fullName":"Khách Vàng","email":"%s","memberLevel":"GOLD"}""".formatted(uniqueEmail()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.memberLevel").value("GOLD"))
                .andExpect(jsonPath("$.phone").doesNotExist());
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "fullName chỉ khoảng trắng | {\"fullName\":\"   \",\"email\":\"EMAIL\"}                          | fullName",
            "thiếu fullName            | {\"email\":\"EMAIL\"}                                            | fullName",
            "email sai định dạng       | {\"fullName\":\"A\",\"email\":\"khong-phai-email\"}             | email",
            "thiếu email               | {\"fullName\":\"A\"}                                             | email",
            "phone quá ngắn            | {\"fullName\":\"A\",\"email\":\"EMAIL\",\"phone\":\"123\"}       | phone",
            "phone không bắt đầu bằng 0| {\"fullName\":\"A\",\"email\":\"EMAIL\",\"phone\":\"1234567890\"}| phone",
            "memberLevel VIP           | {\"fullName\":\"A\",\"email\":\"EMAIL\",\"memberLevel\":\"VIP\"} | memberLevel",
            "memberLevel chữ thường    | {\"fullName\":\"A\",\"email\":\"EMAIL\",\"memberLevel\":\"gold\"}| memberLevel",
    })
    void truongSai_400_detailsDungField_khongTaoBanGhi(String name, String body, String field) throws Exception {
        long before = customerRepository.count();
        postJson(body.replace("EMAIL", uniqueEmail()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.path").value("/api/customers"))
                .andExpect(jsonPath("$.details[*].field").value(hasItem(field)));
        assertThat(customerRepository.count()).isEqualTo(before);
    }

    @Test
    void fullName101KyTu_400() throws Exception {
        long before = customerRepository.count();
        postJson("""
                {"fullName":"%s","email":"%s"}""".formatted("a".repeat(101), uniqueEmail()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[0].field").value("fullName"));
        assertThat(customerRepository.count()).isEqualTo(before);
    }

    @Test
    void nhieuTruongSai_liệtKeTungTruong() throws Exception {
        postJson("""
                {"fullName":"","email":"x","phone":"12","memberLevel":"VIP"}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[*].field").value(hasItem("fullName")))
                .andExpect(jsonPath("$.details[*].field").value(hasItem("email")))
                .andExpect(jsonPath("$.details[*].field").value(hasItem("phone")))
                .andExpect(jsonPath("$.details[*].field").value(hasItem("memberLevel")));
    }

    @Test
    void emailTrung_409_khongTaoBanGhi() throws Exception {
        long before = customerRepository.count();
        postJson("""
                {"fullName":"Trùng","email":"an.nguyen@example.com"}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("CONFLICT"));
        assertThat(customerRepository.count()).isEqualTo(before);
    }

    // ---------- A2: xem ----------

    @Test
    void getCoTonTai_200() throws Exception {
        mvc.perform(get("/api/customers/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.email").value("an.nguyen@example.com"))
                .andExpect(jsonPath("$.memberLevel").value("GOLD"));
    }

    @Test
    void getKhongTonTai_404() throws Exception {
        mvc.perform(get("/api/customers/999999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"))
                .andExpect(jsonPath("$.path").value("/api/customers/999999"));
    }

    @Test
    void getIdKhongPhaiSo_400() throws Exception {
        mvc.perform(get("/api/customers/abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));
    }

    // ---------- A3: danh sách ----------

    @Test
    void danhSach_macDinh_sapXepCreatedAtGiamDan() throws Exception {
        String json = mvc.perform(get("/api/customers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(5))
                .andExpect(jsonPath("$.content", hasSize(lessThanOrEqualTo(5))))
                .andExpect(jsonPath("$.totalElements").value((int) customerRepository.count()))
                .andReturn().getResponse().getContentAsString();

        List<String> createdAts = JsonPath.read(json, "$.content[*].createdAt");
        for (int i = 1; i < createdAts.size(); i++) {
            assertThat(LocalDateTime.parse(createdAts.get(i - 1)))
                    .isAfterOrEqualTo(LocalDateTime.parse(createdAts.get(i)));
        }
    }

    @Test
    void danhSach_haiTrangLienTiepKhongTrungVaDungThuTu() throws Exception {
        String p0 = mvc.perform(get("/api/customers?page=0&size=3")).andReturn().getResponse().getContentAsString();
        String p1 = mvc.perform(get("/api/customers?page=1&size=3")).andReturn().getResponse().getContentAsString();
        List<String> last0 = JsonPath.read(p0, "$.content[*].createdAt");
        List<String> first1 = JsonPath.read(p1, "$.content[*].createdAt");
        List<Integer> ids0 = JsonPath.read(p0, "$.content[*].id");
        List<Integer> ids1 = JsonPath.read(p1, "$.content[*].id");
        assertThat(ids0).doesNotContainAnyElementsOf(ids1);
        assertThat(LocalDateTime.parse(last0.get(last0.size() - 1)))
                .isAfterOrEqualTo(LocalDateTime.parse(first1.get(0)));
    }

    @Test
    void danhSach_pageVuotQua_contentRong_tongVanDung() throws Exception {
        long total = customerRepository.count();
        mvc.perform(get("/api/customers?page=999&size=5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(0)))
                .andExpect(jsonPath("$.page").value(999))
                .andExpect(jsonPath("$.totalElements").value((int) total))
                .andExpect(jsonPath("$.totalPages").value((int) Math.ceil(total / 5.0)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"page=-1", "size=0", "size=21", "page=abc", "size=xyz"})
    void danhSach_thamSoSai_400(String query) throws Exception {
        mvc.perform(get("/api/customers?" + query))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));
    }

    // ---------- A4: lỗi đầu vào khác ----------

    @Test
    void bodyJsonHong_400_dungDinhDangChung() throws Exception {
        postJson("{\"fullName\": \"A\", \"email\": ")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.path").value("/api/customers"))
                .andExpect(jsonPath("$.timestamp").isString())
                .andExpect(jsonPath("$.details").isArray());
    }

    @Test
    void thieuContentType_415_khongPhai500() throws Exception {
        mvc.perform(post("/api/customers").content("{\"fullName\":\"A\",\"email\":\"a@b.com\"}"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.error").value("UNSUPPORTED_MEDIA_TYPE"));
    }

    @Test
    void saiMethod_405() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/customers/1"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.error").value("METHOD_NOT_ALLOWED"));
    }
}
