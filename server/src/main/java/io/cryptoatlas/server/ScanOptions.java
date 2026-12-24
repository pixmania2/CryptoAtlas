package io.cryptoatlas.server;

import java.util.List;

/**
 * What one scan should do.
 *
 * @param probe      contact the servers that the folder's {@code atlas.yaml} lists
 * @param sourceOnly skip compiled code
 * @param recordings Flight Recorder files, besides those in the folder
 */
record ScanOptions(boolean probe, boolean sourceOnly, List<String> recordings) {

    ScanOptions {
        recordings = recordings == null ? List.of() : recordings.stream().map(String::strip).filter(r -> !r.isEmpty()).toList();
    }
}
