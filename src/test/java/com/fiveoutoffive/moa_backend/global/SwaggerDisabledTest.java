package com.fiveoutoffive.moa_backend.global;

import static org.assertj.core.api.Assertions.assertThat;

import com.fiveoutoffive.moa_backend.support.Be2ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** 운영과 같이 SWAGGER_ENABLED 를 켜지 않으면 API 문서가 열리지 않는다. (local 프로필은 기본으로 켠다) */
@TestPropertySource(properties = "SWAGGER_ENABLED=false")
class SwaggerDisabledTest extends Be2ApiTestSupport {

    @Test
    void API_문서와_Swagger_UI_가_열리지_않는다() throws Exception {
        assertThat(mockMvc.perform(MockMvcRequestBuilders.get("/v3/api-docs")).andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(mockMvc.perform(MockMvcRequestBuilders.get("/swagger-ui/index.html")).andReturn().getResponse().getStatus()).isEqualTo(404);
    }
}
