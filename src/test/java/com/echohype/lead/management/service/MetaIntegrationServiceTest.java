package com.echohype.lead.management.service;

import com.echohype.lead.management.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@ExtendWith(MockitoExtension.class)
class MetaIntegrationServiceTest {

    @Mock
    private UserRepository userRepository;

    private MockRestServiceServer mockServer;
    private MetaIntegrationService service;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(builder).build();
        service = new MetaIntegrationService(userRepository, builder.build(), new ObjectMapper());
        ReflectionTestUtils.setField(service, "apiVersion", "v27.0");
    }

    @Test
    void fetchInstagramUserDisplayName_returnsNameAndUsername() {
        mockServer.expect(requestTo("https://graph.facebook.com/v27.0/12345?fields=name,username"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer ig-token"))
                .andRespond(withSuccess("{\"name\":\"Priya Sharma\",\"username\":\"priya_designs\"}", MediaType.APPLICATION_JSON));

        String result = service.fetchInstagramUserDisplayName("12345", "ig-token");

        assertThat(result).isEqualTo("Priya Sharma (@priya_designs)");
        mockServer.verify();
    }

    @Test
    void fetchInstagramUserDisplayName_nameNull_fallsBackToAtUsername() {
        mockServer.expect(requestTo("https://graph.facebook.com/v27.0/12345?fields=name,username"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer ig-token"))
                .andRespond(withSuccess("{\"name\":null,\"username\":\"priya_designs\"}", MediaType.APPLICATION_JSON));

        String result = service.fetchInstagramUserDisplayName("12345", "ig-token");

        assertThat(result).isEqualTo("@priya_designs");
        mockServer.verify();
    }

    @Test
    void fetchInstagramUserDisplayName_onlyName_returnsName() {
        mockServer.expect(requestTo("https://graph.facebook.com/v27.0/12345?fields=name,username"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"name\":\"Priya Sharma\"}", MediaType.APPLICATION_JSON));

        String result = service.fetchInstagramUserDisplayName("12345", "ig-token");

        assertThat(result).isEqualTo("Priya Sharma");
        mockServer.verify();
    }

    @Test
    void fetchInstagramUserDisplayName_apiFailure_returnsNullWithoutThrowing() {
        mockServer.expect(requestTo("https://graph.facebook.com/v27.0/12345?fields=name,username"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":{\"message\":\"Unsupported get request\",\"code\":100}}"));

        String result = service.fetchInstagramUserDisplayName("12345", "ig-token");

        assertThat(result).isNull();
        mockServer.verify();
    }

    @Test
    void fetchInstagramUserDisplayName_blankInputs_returnsNullWithoutHttpCall() {
        assertThat(service.fetchInstagramUserDisplayName(null, "ig-token")).isNull();
        assertThat(service.fetchInstagramUserDisplayName("12345", "   ")).isNull();
        mockServer.verify();
    }
}
