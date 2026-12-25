package com.fernway.records;

import org.apache.commons.codec.digest.DigestUtils;

/** Files for a partner whose format demands an MD5 checksum in the last line. Changing it here alone breaks the partner. */
public class PartnerFeed {

    public String close(String lines) {
        return lines + "END " + DigestUtils.md5Hex(lines) + "\n"; // AK114
    }
}
