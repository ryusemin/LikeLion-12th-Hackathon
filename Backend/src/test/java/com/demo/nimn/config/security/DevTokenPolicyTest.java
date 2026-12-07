package com.demo.nimn.config.security;

import org.springframework.test.context.ActiveProfiles;

/** 로컬(dev)은 HTTP라 Refresh 쿠키에 Secure를 붙이지 않는다. */
@ActiveProfiles({"test", "dev"})
class DevTokenPolicyTest extends AbstractTokenPolicyTest {

    @Override
    boolean expectSecureCookie() {
        return false;
    }
}
