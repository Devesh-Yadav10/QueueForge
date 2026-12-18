package dev.queueforge;

import com.fasterxml.jackson.core.StreamReadConstraints;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration
@Profile("showcase")
class ShowcaseLimits {
  @Bean
  Jackson2ObjectMapperBuilderCustomizer inputLimits() {
    var limits = StreamReadConstraints.builder().maxStringLength(8192).maxNestingDepth(16).build();
    return builder -> builder.postConfigurer(mapper -> mapper.getFactory().setStreamReadConstraints(limits));
  }
}
