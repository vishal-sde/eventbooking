package com.eventbooking.repository;

import com.eventbooking.entity.EarningType;
import com.eventbooking.entity.OrganizerEarning;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface OrganizerEarningRepository extends JpaRepository<OrganizerEarning, Long> {

    Optional<OrganizerEarning> findByPaymentIdAndType(Long paymentId, EarningType type);

    List<OrganizerEarning> findByOrganizerIdOrderByCreatedAtAsc(Long organizerId);

    List<OrganizerEarning> findByOrganizerIdAndPayoutIdIsNull(Long organizerId);

    List<OrganizerEarning> findByPayoutIdIsNull();

    List<OrganizerEarning> findByPayoutIdOrderByCreatedAtAsc(Long payoutId);

    /**
     * Claims entries for a payout. Only rows still unclaimed are taken, so two payouts racing for
     * the same entries can't both get them: the caller checks the count and rolls back if short.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update OrganizerEarning e set e.payoutId = :payoutId where e.id in :ids and e.payoutId is null")
    int claim(@Param("payoutId") Long payoutId, @Param("ids") Collection<Long> ids);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update OrganizerEarning e set e.payoutId = null where e.payoutId = :payoutId")
    int release(@Param("payoutId") Long payoutId);
}
