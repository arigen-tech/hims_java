package com.hims.m2.source;

import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class CareContextSources {

    private final Map<String, CareContextSource> byCode = new HashMap<>();


    public CareContextSources(List<CareContextSource> all) {
        all.forEach(s -> byCode.put(s.code(), s));
    }

    public Optional<CareContextSource> find(String code) {
        return code == null ? Optional.empty() : Optional.ofNullable(byCode.get(code.trim().toUpperCase()));
    }

    /** Throws when the source is unknown or not enabled yet. */
    public CareContextSource require(String code) {
        return find(code).filter(CareContextSource::enabled)
                .orElseThrow(() -> new IllegalStateException("Care context source not supported: " + code));
    }

    public Collection<CareContextSource> all() { return byCode.values(); }

}