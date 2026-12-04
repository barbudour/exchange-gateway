package multitool.exchange.exchange;

import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Клиент внешней системы. Все взаимодействия идут только через него. */
@Component
public class EmulatorClient {

  private final RestClient client;

  public EmulatorClient(@Value("${emulator.base-url}") String baseUrl) {
    this.client = RestClient.builder().baseUrl(baseUrl).build();
  }

  public record SubmitResult(int status, String body) {}

  public SubmitResult submit(UUID businessKey, UUID deliveryId, String title, String payload) {
    Map<String, Object> body = new java.util.HashMap<>();
    body.put("businessKey", businessKey.toString());
    body.put("deliveryId", deliveryId.toString());
    body.put("title", title);
    body.put("payload", parsePayload(payload));
    try {
      return new SubmitResult(
          200,
          client
              .post()
              .uri("/executions")
              .contentType(MediaType.APPLICATION_JSON)
              .body(body)
              .retrieve()
              .body(String.class));
    } catch (org.springframework.web.client.HttpClientErrorException e) {
      return new SubmitResult(e.getStatusCode().value(), e.getResponseBodyAsString());
    } catch (org.springframework.web.client.HttpServerErrorException e) {
      return new SubmitResult(e.getStatusCode().value(), e.getResponseBodyAsString());
    } catch (org.springframework.web.client.RestClientException e) {
      return new SubmitResult(503, e.getMessage());
    }
  }

  /** Забирает непрочитанные результаты; эмулятор не знает адреса приложения. */
  @SuppressWarnings("unchecked")
  public java.util.List<java.util.Map<String, Object>> pullResults() {
    try {
      var list = client.post().uri("/results/pull").retrieve().body(java.util.List.class);
      return list == null ? java.util.List.of() : list;
    } catch (RuntimeException e) {
      return java.util.List.of();
    }
  }

  private static Object parsePayload(String payload) {
    try {
      return new com.fasterxml.jackson.databind.ObjectMapper()
          .readValue(payload, java.util.Map.class);
    } catch (Exception e) {
      return java.util.Map.of();
    }
  }

  @SuppressWarnings("unchecked")
  public Map<String, Object> journal(UUID businessKey) {
    try {
      return client
          .get()
          .uri(uri -> uri.path("/executions").queryParam("businessKey", businessKey).build())
          .retrieve()
          .body(Map.class);
    } catch (RuntimeException e) {
      return null;
    }
  }
}
