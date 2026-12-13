package io.github.haleshin.cloudshop.receipt;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import com.amazonaws.services.lambda.runtime.ClientContext;
import com.amazonaws.services.lambda.runtime.CognitoIdentity;
import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.logging.LogLevel;

/** A minimal Lambda context whose logger keeps every line, with its level, for the asserts. */
final class TestContext implements Context {

    record Line(LogLevel level, String text) {
    }

    final List<Line> lines = new ArrayList<>();

    final LambdaLogger logger = new LambdaLogger() {
        @Override
        public void log(String message) {
            lines.add(new Line(LogLevel.UNDEFINED, message));
        }

        @Override
        public void log(byte[] message) {
            log(new String(message, StandardCharsets.UTF_8));
        }

        @Override
        public void log(String message, LogLevel level) {
            lines.add(new Line(level, message));
        }
    };

    List<String> texts() {
        return lines.stream().map(Line::text).toList();
    }

    @Override public LambdaLogger getLogger() { return logger; }
    @Override public String getAwsRequestId() { return "test-request"; }
    @Override public String getLogGroupName() { return "/aws/lambda/cloudshop-receipt"; }
    @Override public String getLogStreamName() { return "test"; }
    @Override public String getFunctionName() { return "cloudshop-receipt"; }
    @Override public String getFunctionVersion() { return "$LATEST"; }
    @Override public String getInvokedFunctionArn() { return "arn:aws:lambda:eu-central-1:000000000000:function:cloudshop-receipt"; }
    @Override public CognitoIdentity getIdentity() { return null; }
    @Override public ClientContext getClientContext() { return null; }
    @Override public int getRemainingTimeInMillis() { return 60_000; }
    @Override public int getMemoryLimitInMB() { return 1024; }
}
