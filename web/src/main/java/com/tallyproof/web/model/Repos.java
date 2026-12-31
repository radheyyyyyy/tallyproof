package com.tallyproof.web.model;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.time.Instant;
import java.util.*;

public interface Repos {
    interface Users extends JpaRepository<UserAccount, UUID> { Optional<UserAccount> findByEmail(String email); }
    interface Tokens extends JpaRepository<LoginToken, String> {
        void deleteByExpiresAtBefore(Instant t);
        /** marks a link used in one step, so two clicks at the same moment can't both sign in; 1 = this call won */
        @org.springframework.data.jpa.repository.Modifying
        @Query("update LoginToken t set t.used = true where t.tokenHash = ?1 and t.used = false and t.expiresAt > ?2")
        int claim(String tokenHash, Instant now);
        @Query("select count(t) from LoginToken t where t.expiresAt > ?1")
        long countExpiringAfter(Instant t);
        /** the newest link still open for an email: only its code is accepted */
        Optional<LoginToken> findFirstByEmailAndUsedFalseAndExpiresAtAfterOrderByExpiresAtDesc(String email, Instant now);
    }
    interface Sessions extends JpaRepository<WebSession, String> { void deleteByExpiresAtBefore(Instant t); }
    interface Checks extends JpaRepository<CheckJob, UUID> {
        List<CheckJob> findTop50ByUserIdOrderByCreatedAtDesc(UUID userId);
        /** search by report name or client (q is already lower-case with % and _ escaped), optionally one client only */
        @Query("select c from CheckJob c where c.userId = :u and (:q = '' or lower(c.reportName) like concat('%', :q, '%') escape '\\' or lower(coalesce(c.client, '')) like concat('%', :q, '%') escape '\\') and (:cl = '' or c.client = :cl) order by c.createdAt desc")
        List<CheckJob> search(@org.springframework.data.repository.query.Param("u") UUID u, @org.springframework.data.repository.query.Param("q") String q,
                              @org.springframework.data.repository.query.Param("cl") String client, org.springframework.data.domain.Pageable page);
        @Query("select c.client, count(c) from CheckJob c where c.userId = ?1 and c.client is not null group by c.client order by max(c.createdAt) desc")
        List<Object[]> clientsOf(UUID userId);
        @Query("select count(c) from CheckJob c where c.userId = ?1 and c.createdAt >= ?2 and c.status <> com.tallyproof.web.model.CheckJob.Status.FAILED")
        long countUsedSince(UUID userId, Instant since);
        @Query("select count(c) from CheckJob c where c.userId = ?1 and (c.status = com.tallyproof.web.model.CheckJob.Status.QUEUED or c.status = com.tallyproof.web.model.CheckJob.Status.RUNNING)")
        long countWaiting(UUID userId);
        List<CheckJob> findByStatusIn(Collection<CheckJob.Status> s);
        /** checks from anyone still waiting or running that were sent in before this one, for "n ahead of you" */
        @Query("select count(c) from CheckJob c where c.createdAt < ?1 and (c.status = com.tallyproof.web.model.CheckJob.Status.QUEUED or c.status = com.tallyproof.web.model.CheckJob.Status.RUNNING)")
        long countAhead(Instant createdAt);
        /** this month's finished checks, for the totals at the top of the dashboard */
        @Query("select coalesce(sum(c.matched),0), coalesce(sum(c.wrong),0), coalesce(sum(c.notChecked),0) from CheckJob c where c.userId = ?1 and c.createdAt >= ?2 and c.status = com.tallyproof.web.model.CheckJob.Status.DONE")
        List<Object[]> figureTotalsSince(UUID userId, Instant since);
        long countByNotifiedAtAfter(Instant t);
        @org.springframework.data.jpa.repository.Modifying
        @org.springframework.transaction.annotation.Transactional
        @Query("update CheckJob c set c.notify = ?2 where c.id = ?1")
        int setNotify(UUID id, Boolean on);
    }
    interface Files extends JpaRepository<StoredFile, UUID> {
        List<StoredFile> findByCheckId(UUID checkId);
        @Query("select f from StoredFile f where f.checkId = ?1 and f.path like 's%'")
        List<StoredFile> findSheetsOf(UUID checkId);
        boolean existsByCheckId(UUID checkId);
        @org.springframework.data.jpa.repository.Modifying
        @org.springframework.transaction.annotation.Transactional
        @Query("delete from StoredFile f where f.checkId = ?1")
        int deleteForCheck(UUID checkId);
        @org.springframework.data.jpa.repository.Modifying
        @org.springframework.transaction.annotation.Transactional
        @Query("delete from StoredFile f where f.createdAt < ?1")
        int deleteOlderThan(Instant t);
    }
    interface Keys extends JpaRepository<AppKey, String> { }
    interface Proofs extends JpaRepository<ProofLink, String> { List<ProofLink> findByCheckIdOrderByCreatedAtDesc(UUID checkId); }
}
