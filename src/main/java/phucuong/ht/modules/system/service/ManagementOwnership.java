package phucuong.ht.modules.system.service;

import org.springframework.security.core.Authentication;
import phucuong.ht.common.security.AccountScopeResolver;
import phucuong.ht.modules.auth.repository.AccountRepository;

import java.util.UUID;

/**
 * Quyền sở hữu vai trò / tài khoản theo người tạo (created_by):
 * - SUPER_ADMIN chỉ quản lý dữ liệu hệ thống hoặc do super-admin tạo;
 * - các cấp giáo phận / giáo hạt / giáo xứ chỉ quản lý dữ liệu do chính tài khoản hoặc cấp đó tạo.
 */
final class ManagementOwnership {

    private ManagementOwnership() {
    }

    static boolean isSuperAdminOwned(String createdBy) {
        return createdBy != null && ("super-admin".equalsIgnoreCase(createdBy.trim()) || "system".equalsIgnoreCase(createdBy.trim()));
    }

    /**
     * Người tạo là chính tài khoản đang thao tác, hoặc là tài khoản cùng cấp trong cùng đơn vị
     * (cùng giáo phận / giáo hạt / giáo xứ). Cấp của người thao tác lấy từ quyền; đơn vị của hai bên suy ra từ phạm vi hiệu lực
     * (gắn trực tiếp hoặc qua giáo xứ / huynh trưởng), cùng cấp nghĩa là cùng bậc vai trò cao nhất.
     */
    static boolean isOwnedByActorScope(AccountRepository accountRepository, Authentication authentication, String actorUsername, String actorAuditActor, String createdBy) {
        return isOwnedByActorScope(accountRepository, actorUsername, actorAuditActor, createdBy,
                AccountScopeResolver.levelOf(authentication), false);
    }

    /** Chỉ dùng khi đặt lại mật khẩu: cấp trên được thao tác với tài khoản do cấp dưới cùng phạm vi tạo. */
    static boolean isOwnedByActorOrLowerScope(AccountRepository accountRepository, String actorUsername,
                                              String actorAuditActor, String createdBy, AccountScopeResolver.Level level) {
        return isOwnedByActorScope(accountRepository, actorUsername, actorAuditActor, createdBy, level, true);
    }

    private static boolean isOwnedByActorScope(AccountRepository accountRepository, String actorUsername,
                                               String actorAuditActor, String createdBy, AccountScopeResolver.Level level,
                                               boolean includeLowerTiers) {
        if (createdBy == null || createdBy.isBlank()) {
            return false;
        }
        String creator = createdBy.trim();
        if (creator.equalsIgnoreCase(actorUsername) || creator.equalsIgnoreCase(actorAuditActor)) {
            return true;
        }
        if (actorUsername == null || accountRepository == null) {
            return false;
        }
        if (level == null) {
            return false;
        }
        String creatorUsername = resolveCreatorUsername(accountRepository, creator, includeLowerTiers);
        if (creatorUsername == null) {
            return false;
        }
        UUID actorUnit = unitAt(accountRepository, actorUsername, level);
        Integer actorTier = accountRepository.findHighestActiveRoleOrder(actorUsername);
        Integer creatorTier = accountRepository.findHighestActiveRoleOrder(creatorUsername);
        return actorUnit != null
                && actorTier != null
                && actorUnit.equals(unitAt(accountRepository, creatorUsername, level))
                && creatorTier != null
                && (includeLowerTiers ? creatorTier >= actorTier : actorTier.equals(creatorTier));
    }

    private static String resolveCreatorUsername(AccountRepository accountRepository, String creator, boolean includeLowerTiers) {
        if (accountRepository.existsByUsername(creator)) {
            return creator;
        }
        if (!includeLowerTiers) {
            return null;
        }
        try {
            // Admin gắn Huynh Trưởng ghi leaderId vào created_by. Chỉ nhận một tài khoản đang hoạt động để tránh mơ hồ.
            java.util.List<String> usernames = accountRepository.findActiveUsernamesByLeaderId(UUID.fromString(creator));
            return usernames != null && usernames.size() == 1 ? usernames.getFirst() : null;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static UUID unitAt(AccountRepository accountRepository, String username, AccountScopeResolver.Level level) {
        return switch (level) {
            case DIOCESE -> accountRepository.findActiveDioceseIdByUsername(username).orElse(null);
            case DEANERY -> accountRepository.findActiveDeaneryIdByUsername(username).orElse(null);
            case PARISH -> accountRepository.findActiveParishIdByUsername(username).orElse(null);
        };
    }
}
