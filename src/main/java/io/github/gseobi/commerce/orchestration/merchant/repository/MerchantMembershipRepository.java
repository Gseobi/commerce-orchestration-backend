package io.github.gseobi.commerce.orchestration.merchant.repository;

import io.github.gseobi.commerce.orchestration.merchant.entity.MerchantMembership;
import io.github.gseobi.commerce.orchestration.merchant.entity.MembershipRole;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MerchantMembershipRepository extends JpaRepository<MerchantMembership, Long> {

    boolean existsByMerchantIdAndRole(Long merchantId, MembershipRole role);

    boolean existsByMerchantIdAndActorId(Long merchantId, String actorId);

    long countByMerchantIdAndRoleAndActiveTrue(Long merchantId, MembershipRole role);

    Optional<MerchantMembership> findByMerchantIdAndActorIdAndActiveTrue(Long merchantId, String actorId);
}
