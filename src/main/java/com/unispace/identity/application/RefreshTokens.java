package com.unispace.identity.application;

import java.util.List;

public interface RefreshTokens {
    String generate();

    byte[] digest(String token);

    default List<byte[]> verificationDigests(String token) { return List.of(digest(token)); }
}
