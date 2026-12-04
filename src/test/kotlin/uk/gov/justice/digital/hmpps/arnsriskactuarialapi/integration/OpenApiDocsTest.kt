package uk.gov.justice.digital.hmpps.arnsriskactuarialapi.integration

import com.jayway.jsonpath.JsonPath
import io.swagger.v3.core.util.Json31
import io.swagger.v3.oas.models.OpenAPI
import net.minidev.json.JSONArray
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.http.MediaType
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class OpenApiDocsTest : IntegrationTestBase() {
  @LocalServerPort
  private val port: Int = 0

  @Test
  fun `open api docs are available`() {
    webTestClient.get()
      .uri("/swagger-ui/index.html?configUrl=/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
  }

  @Test
  fun `open api docs redirect to correct page`() {
    webTestClient.get()
      .uri("/swagger-ui.html")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().is3xxRedirection
      .expectHeader().value("Location") { it.contains("/swagger-ui/index.html?configUrl=/v3/api-docs/swagger-config") }
  }

  @Test
  fun `the open api json contains documentation`() {
    webTestClient.get()
      .uri("/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
      .expectBody()
      .jsonPath("paths").isNotEmpty
  }

  @Test
  fun `the open api json contains the version number`() {
    webTestClient.get()
      .uri("/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
      .expectBody().jsonPath("info.version").value<String> {
        assertThat(it).startsWith(DateTimeFormatter.ISO_DATE.format(LocalDate.now()))
      }
  }

  private fun getOpenApi(): OpenAPI =
    webTestClient.get()
      .uri("/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
      .expectBody(String::class.java)
      .returnResult()
      .responseBody
      .let { Json31.mapper().readValue(it, OpenAPI::class.java) }

  @Test
  fun `the open api json is valid`() {
    val openApi = getOpenApi()

    assertThat(openApi.openapi).startsWith("3.")
    assertThat(openApi.info?.title).isNotBlank()
    assertThat(openApi.paths).isNotEmpty()
  }

  @Test
  fun `the open api json path security requirements are valid`() {
    val openApi = getOpenApi()

    val definedSecuritySchemes = openApi.components?.securitySchemes?.keys.orEmpty()
    assertThat(definedSecuritySchemes).isNotEmpty()

    openApi.paths.forEach { (path, pathItem) ->
      pathItem.readOperationsMap().forEach { (httpMethod, operation) ->
        val operationSecurity = operation.security.orEmpty().flatMap { it.keys }
        assertThat(operationSecurity)
          .withFailMessage("$httpMethod $path references undefined security scheme(s): $operationSecurity (allowed: $definedSecuritySchemes)")
          .isSubsetOf(definedSecuritySchemes)
      }
    }
  }

  @ParameterizedTest
  @CsvSource(value = ["arns-risk-actuarial-api-role, ROLE_ARNS_RISK_ACTUARIAL"])
  fun `the security scheme is setup for bearer tokens`(key: String, role: String) {
    webTestClient.get()
      .uri("/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
      .expectBody()
      .jsonPath("$.components.securitySchemes.$key.type").isEqualTo("http")
      .jsonPath("$.components.securitySchemes.$key.scheme").isEqualTo("bearer")
      .jsonPath("$.components.securitySchemes.$key.description").value<String> {
        assertThat(it).contains(role)
      }
      .jsonPath("$.components.securitySchemes.$key.bearerFormat").isEqualTo("JWT")
      .jsonPath("$.security[0].$key").isEqualTo(JSONArray().apply { this.add("read") })
  }

  @Test
  fun `all endpoints have a security scheme defined`() {
    val allowedUnsecuredPaths = listOf("/admin/update-offence-mapping")

    val jsonResponse = webTestClient.get()
      .uri("/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
      .expectBody()
      .returnResult()
      .responseBody
      ?.toString(Charsets.UTF_8)
      ?: error("No response body")

    val paths: Map<String, Map<String, Any>> = JsonPath.parse(jsonResponse).read("$.paths")

    paths
      .filterKeys { it !in allowedUnsecuredPaths }
      .forEach { (path, operations) ->
        operations.forEach { (method, operation) ->
          check((operation as Map<*, *>).containsKey("security")) {
            "Missing security for $method $path"
          }
        }
      }
  }
}
