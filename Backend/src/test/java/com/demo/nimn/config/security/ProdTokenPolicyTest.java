package com.demo.nimn.config.security;

import org.springframework.test.context.ActiveProfiles;

/** 운영(prod)은 HTTPS라 Refresh 쿠키에 Secure를 붙인다. */
@ActiveProfiles({"test", "prod"})
class ProdTokenPolicyTest extends AbstractTokenPolicyTest {

    @Override
    boolean expectSecureCookie() {
        return true;
    }
}
