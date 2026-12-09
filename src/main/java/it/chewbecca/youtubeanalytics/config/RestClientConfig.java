package it.chewbecca.youtubeanalytics.config;

import it.chewbecca.youtubeanalytics.growthhub.GrowthHubApiBudget;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

@Configuration
public class RestClientConfig {

    @Bean
    RestClient googleRestClient(RestClient.Builder builder, ObjectProvider<GrowthHubApiBudget> budget) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();

        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(30));
        return builder.requestFactory((uri, method) -> {
            budget.ifAvailable(guard -> guard.reserve(uri, method));
            return requestFactory.createRequest(uri, method);
        }).build();
    }
}
