package phucuong.ht.modules.parish.helper;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import phucuong.ht.common.exception.ApiException;
import phucuong.ht.common.utils.securityUtils;
import phucuong.ht.common.validation.CommonValidationHelper;
import phucuong.ht.modules.auth.repository.AccountRepository;
import phucuong.ht.modules.deanery.model.entity.Deanery;
import phucuong.ht.modules.deanery.repository.DeaneryRepository;
import phucuong.ht.modules.diocese.model.entity.Diocese;
import phucuong.ht.modules.parish.model.entity.Parish;
import phucuong.ht.modules.parish.security.ParishAccessEvaluator;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ParishScopeHelperTest {
    private final securityUtils security = mock(securityUtils.class);
    private final AccountRepository accounts = mock(AccountRepository.class);
    private final ParishScopeHelper helper = new ParishScopeHelper(
            security, accounts, new CommonValidationHelper(security), mock(DeaneryRepository.class));
    private final Authentication authentication = mock(Authentication.class);

    @Test
    void dioceseAdminCanMoveParishBetweenDeaneriesInOwnDiocese() {
        UUID dioceseId = UUID.randomUUID();
        allowDioceseUpdate(dioceseId);

        assertDoesNotThrow(() -> helper.enforceDeaneryChangeScope(
                authentication, parish(deanery(dioceseId)), deanery(dioceseId)));
    }

    @Test
    void dioceseAdminCannotMoveParishToAnotherDiocese() {
        UUID dioceseId = UUID.randomUUID();
        allowDioceseUpdate(dioceseId);

        assertThrows(ApiException.class, () -> helper.enforceDeaneryChangeScope(
                authentication, parish(deanery(dioceseId)), deanery(UUID.randomUUID())));
    }

    @Test
    void parishAdminCannotMoveParishBetweenDeaneries() {
        UUID dioceseId = UUID.randomUUID();

        assertThrows(ApiException.class, () -> helper.enforceDeaneryChangeScope(
                authentication, parish(deanery(dioceseId)), deanery(dioceseId)));
    }

    private void allowDioceseUpdate(UUID dioceseId) {
        when(security.hasAuthority(authentication, ParishAccessEvaluator.UPDATE_DIOCESE)).thenReturn(true);
        when(security.currentUsername(authentication)).thenReturn("admin-diocese");
        when(accounts.findActiveDioceseIdByUsername("admin-diocese")).thenReturn(Optional.of(dioceseId));
    }

    private Parish parish(Deanery deanery) {
        Parish parish = new Parish();
        parish.setDeanery(deanery);
        return parish;
    }

    private Deanery deanery(UUID dioceseId) {
        Diocese diocese = new Diocese();
        diocese.setId(dioceseId);
        Deanery deanery = new Deanery();
        deanery.setId(UUID.randomUUID());
        deanery.setDiocese(diocese);
        return deanery;
    }
}
