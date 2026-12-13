package io.github.haleshin.cloudshop.probe;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.web.servlet.MockMvc;

// No app.probe.enabled: the default (false) from application.yaml applies.
@WebMvcTest
class AwsProbeDisabledTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void probeDoesNotExist() throws Exception {
        mvc.perform(post("/internal/probe/aws")).andExpect(status().isNotFound());
    }
}
