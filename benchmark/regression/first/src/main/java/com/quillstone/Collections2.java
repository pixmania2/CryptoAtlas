package com.quillstone;

import java.security.GeneralSecurityException;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;

class Collections2 {

    enum Tier { GOLD, BRONZE }

    private static final String[] SUPPORTED = {"AES/CBC/PKCS5Padding", "RC2/CBC/PKCS5Padding"};
    private static final List<String> ORDER = List.of("AES/GCM/NoPadding", "DES/CBC/PKCS5Padding");
    private final Map<Tier, String> byTier = new EnumMap<>(Tier.class);

    Collections2() {
        byTier.put(Tier.GOLD, "ChaCha20-Poly1305");
        byTier.put(Tier.BRONZE, "Blowfish");
    }

    Cipher indexed() throws GeneralSecurityException {
        return Cipher.getInstance(SUPPORTED[1]); // AK513
    }

    Cipher first() throws GeneralSecurityException {
        return Cipher.getInstance(ORDER.get(0)); // AK514
    }

    Cipher tier(Tier tier) throws GeneralSecurityException {
        return Cipher.getInstance(byTier.get(tier)); // AK515
    }

    KeyGenerator family() throws GeneralSecurityException {
        String name = "AES/CBC/PKCS5Padding".split("/")[0];
        KeyGenerator generator = KeyGenerator.getInstance(name); // AK516
        generator.init(192);
        return generator;
    }

    void warmUp() {
        Stream.of("AES/CTR/NoPadding", "DESede/ECB/NoPadding").forEach(name -> {
            try {
                Cipher.getInstance(name); // AK517
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    Cipher parts(boolean safe) throws GeneralSecurityException {
        String name = "AES";
        name += "/" + (safe ? "GCM" : "ECB");
        name += "/NoPadding";
        return Cipher.getInstance(name); // AK518
    }
}
