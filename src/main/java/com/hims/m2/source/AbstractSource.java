package com.hims.m2.source;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Transactional
abstract class AbstractSource implements CareContextSource {

    @PersistenceContext
    protected EntityManager em;

    protected boolean exists(String jpql, Long id) {
        return em.createQuery(jpql, Long.class).setParameter("id", id).getSingleResult() > 0;
    }

    protected boolean exists(String jpql, Long id, Long pid) {
        return em.createQuery(jpql, Long.class).setParameter("id", id).setParameter("pid", pid)
                .getSingleResult() > 0;
    }

    protected int update(String jpql, Long id, Long pid, LocalDateTime at) {
        return em.createQuery(jpql).setParameter("id", id).setParameter("pid", pid)
                .setParameter("at", at).executeUpdate();
    }

    protected Long firstId(String jpql, Long id) {
        return em.createQuery(jpql, Long.class).setParameter("id", id)
                .getResultStream().findFirst().orElse(null);
    }
}