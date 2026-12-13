package io.github.haleshin.cloudshop.cosmos;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/**
 * Creates the bean only when {@code app.cosmos.endpoint} is set and not blank (in the cloud).
 * On the laptop and in tests there is no endpoint, so the app starts without Cosmos, the cart,
 * orders or the receipt callback: those routes answer 404.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnExpression("!'${app.cosmos.endpoint:}'.isBlank()")
public @interface ConditionalOnCosmos {
}
