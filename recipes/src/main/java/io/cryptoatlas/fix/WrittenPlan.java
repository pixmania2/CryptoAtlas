package io.cryptoatlas.fix;

import io.cryptoatlas.core.model.Finding;

import java.util.List;

/**
 * What a person has to do where no safe automatic change exists.
 *
 * @param why why this is not changed by a program
 */
public record WrittenPlan(String title, String why, List<String> steps) {

    static WrittenPlan of(Finding f, String reason) {
        String name = f.algorithm().displayName();
        io.cryptoatlas.core.plan.Change kind = io.cryptoatlas.core.plan.Change.of(f);
        WrittenPlan general = switch (kind) {
            case PLATFORM, KEY_EXCHANGE -> new WrittenPlan("Move " + name + " to ML-KEM-768",
                    "Both sides of a key exchange, and often a message format between them, have to change together.",
                    List.of("List everyone who takes part in this exchange, and everything that stores a message made with it.",
                            "Move to Java 24 or newer, or to a library that has ML-KEM.",
                            "Send both the old exchange and ML-KEM-768, and derive the key from both results with HKDF. The connection is then safe as long as one of the two holds.",
                            "Give the message format a version number, so that old and new messages can be told apart.",
                            "Update every receiver, then the senders, and drop the old exchange last.",
                            "Encrypt data again that is stored and has to stay secret for years."));
            case SIGNATURE -> new WrittenPlan("Move " + name + " to ML-DSA-65",
                    "Whoever checks these signatures has to accept the new ones first, and that is often another program or company.",
                    List.of("List everyone who checks these signatures.",
                            "Check that a signature of about 3,300 bytes and a public key of about 2,000 bytes fit where they are sent and stored.",
                            "Teach every checker to accept both kinds, chosen by an algorithm name in the message.",
                            "Make an ML-DSA-65 key, publish its public part, and sign with both keys for a while.",
                            "Stop the old signature once nobody relies on it.",
                            "Signatures that must be trusted for many years need a new signature or a timestamp before a quantum computer exists."));
            case CERTIFICATE -> new WrittenPlan("Replace the certificate",
                    "A certificate needs an issuer, and a program cannot ask one in your name.",
                    List.of("Find out who issued it and which servers and programs hold it.",
                            "If its key is RSA below 2048 bits or its signature uses SHA-1, ask for a new one now, with RSA-3072 or P-256 and SHA-256.",
                            "Ask the issuer when it will offer ML-DSA, and keep the lifetime short until then.",
                            "Automate the renewal, so that the next change is a small one."));
            case TRUST -> new WrittenPlan("Update the trusted certificates", "The list belongs to whoever publishes it.",
                    List.of("Take the newest list from its publisher.", "Remove authorities that you do not need.", "Repeat this once the publisher adds post-quantum authorities."));
            case KEY -> new WrittenPlan("Replace the key", "Everything that knows this key has to learn the new one, and the key itself must never pass through this tool.",
                    List.of("List what uses the key: servers, partners, certificates and stored data.", "Make the new key where it will be used, and keep it out of the source code.",
                            "Let both keys work for a while.", "Withdraw the old key and delete it, also from the history of the repository."));
            case HASH -> new WrittenPlan("Replace " + name + " by SHA-256", "Stored values or another program may depend on this hash.",
                    List.of("Find out who else calculates or stores this hash.", "If a protocol demands it, move to a newer version of the protocol, or write down why it is acceptable here.",
                            "Otherwise add the SHA-256 value next to the old one, and fill it in for stored data.", "Switch every comparison to the new value, then delete the old one."));
            case PASSWORD -> new WrittenPlan("Move stored passwords to a stronger hash", "Only the owner of a password knows it, so stored values can only change when that person logs in.",
                    List.of("Store the name of the method and its cost next to each password hash.", "At the next successful login, hash the password with Argon2id, or with PBKDF2, SHA-256 and at least 600,000 rounds, and store that.",
                            "After some months, ask the remaining users to choose a new password.", "Delete the old method."));
            case CIPHER -> new WrittenPlan("Move " + name + " to AES-256-GCM", "The new method needs another key, and stored data has to be encrypted again.",
                    List.of("Find out where the data is stored and who reads it.", "Make a new 256-bit AES key where your other keys are kept. The old key must not be used for it.",
                            "Put a version mark in front of new data, and teach every reader both kinds.", "Switch the writers.", "Encrypt the stored data again.", "Delete the old key and the code that reads the old kind."));
            case TLS -> new WrittenPlan("Move this connection to TLS 1.3 with X25519MLKEM768", "This place has no recipe yet, or the other side has to change first.",
                    List.of("Find out which versions the other side supports.", "Offer TLS 1.3 and 1.2 only.", "Update to Java 27 or OpenSSL 3.5, which have the hybrid key exchange.",
                            "Put X25519MLKEM768 first in the list of groups and keep X25519 as the second choice.", "Scan with --probe again to see what the server really accepts."));
            case SSH -> new WrittenPlan("Move SSH to a post-quantum key exchange", "The programs on the other side may be too old for it.",
                    List.of("Update the server and the clients to OpenSSH 9.9 or newer.", "Put mlkem768x25519-sha256 first in KexAlgorithms.", "Host and user keys stay classical for now, because OpenSSH has no post-quantum ones yet."));
            case LIBRARY -> new WrittenPlan("Update or replace the library", "The cryptography is inside a library, so its authors have to change it.",
                    List.of("Look for a newer version and read its notes about cryptography.", "Look for a setting that chooses the algorithm.", "If there is neither, ask its authors or look for another library."));
        };
        return new WrittenPlan(general.title, reason == null ? general.why : reason, general.steps);
    }
}
