package io.github.haleshin.cloudshop.products;

import java.net.http.HttpClient;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** The HTTP client for DummyJSON. */
@Configuration(proxyBeanMethods = false)
public class ProductsConfig {

    /**
     * The JDK's own HTTP client, chosen explicitly: otherwise Spring would pick Apache HttpClient,
     * which the AWS SDK happens to bring along. Short timeouts, so a slow DummyJSON can't hang
     * a request for long; the catalog then serves its last good copy.
     */
    static JdkClientHttpRequestFactory requestFactory(ProductsProperties props) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(props.connectTimeout()).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(props.readTimeout());
        return factory;
    }

    @Bean
    public RestClient dummyJsonClient(RestClient.Builder builder, ProductsProperties props) {
        return builder.baseUrl(props.baseUrl()).requestFactory(requestFactory(props)).build();
    }
}
