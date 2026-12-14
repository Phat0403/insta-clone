package dev.instaclone.common.id;

import com.github.f4b6a3.tsid.TsidCreator;
import org.springframework.stereotype.Component;

/**
 * Time-sortable 64-bit ids (TSID: 42-bit millisecond timestamp, then node and counter bits), so
 * newer rows sort after older ones and ids double as a creation-time cursor. Ids leave the API as
 * strings because JavaScript numbers lose precision above 2^53.
 */
@Component
public class IdGenerator {

    public long next() {
        return TsidCreator.getTsid().toLong();
    }
}
