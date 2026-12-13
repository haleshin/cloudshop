package io.github.haleshin.cloudshop.aws;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/**
 * Creates the bean only when {@code app.aws.role-arn} is set and not blank (in the cloud).
 * On the laptop and in tests there is no role ARN, so the app starts without any AWS beans.
 * ({@code @ConditionalOnProperty} would also match an empty {@code APP_AWS_ROLE_ARN=""}.)
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnExpression("!'${app.aws.role-arn:}'.isBlank()")
public @interface ConditionalOnAwsRole {
}
