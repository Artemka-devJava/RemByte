package com.rembyte.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PublicPhotoLinkServiceTest {

    private final PublicPhotoLinkService service = new PublicPhotoLinkService(120, "test-secret");

    private static String sigOf(String link) {
        return link.replaceAll(".*[?&]sig=([^&]+).*", "$1");
    }

    private static long expOf(String link) {
        return Long.parseLong(link.replaceAll(".*[?&]exp=(\\d+).*", "$1"));
    }

    @Test
    void link_containsSignatureAndExpiry() {
        String link = service.link(42L, "1699999999999-abc.jpg");

        assertThat(link).startsWith("/public/order-photo/42/1699999999999-abc.jpg?exp=");
        assertThat(link).contains("&sig=");
        assertThat(expOf(link)).isGreaterThan(System.currentTimeMillis() / 1000);
    }

    @Test
    void verify_acceptsFreshLink() {
        String link = service.link(42L, "photo.jpg");

        assertThat(service.verify(42L, "photo.jpg", expOf(link), sigOf(link))).isTrue();
        // ровно в момент истечения ссылка ещё работает
        assertThat(service.verify(42L, "photo.jpg", expOf(link), sigOf(link), expOf(link))).isTrue();
    }

    @Test
    void verify_rejectsExpiredLink() {
        String link = service.link(42L, "photo.jpg");
        long exp = expOf(link);

        assertThat(service.verify(42L, "photo.jpg", exp, sigOf(link), exp + 1)).isFalse();
    }

    @Test
    void verify_rejectsTamperedFileOrderOrSignature() {
        String link = service.link(42L, "photo.jpg");
        long exp = expOf(link);
        String sig = sigOf(link);

        assertThat(service.verify(43L, "photo.jpg", exp, sig)).isFalse();
        assertThat(service.verify(42L, "other.jpg", exp, sig)).isFalse();
        assertThat(service.verify(42L, "photo.jpg", exp + 1, sig)).isFalse();
        assertThat(service.verify(42L, "photo.jpg", exp, "nomac")).isFalse();
        assertThat(service.verify(42L, "photo.jpg", null, sig)).isFalse();
        assertThat(service.verify(42L, "photo.jpg", exp, null)).isFalse();
    }

    @Test
    void differentSecretsProduceDifferentSignatures() {
        PublicPhotoLinkService other = new PublicPhotoLinkService(120, "another-secret");
        String link = service.link(7L, "a.jpg");

        assertThat(other.verify(7L, "a.jpg", expOf(link), sigOf(link))).isFalse();
    }
}
