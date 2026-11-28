package phucuong.ht.modules.certificate.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import phucuong.ht.common.utils.securityUtils;
import phucuong.ht.modules.certificate.model.entity.Certificate;
import phucuong.ht.modules.certificate.repository.CertificateRepository;
import phucuong.ht.modules.deanery.model.entity.Deanery;
import phucuong.ht.modules.leader.model.entity.Leader;
import phucuong.ht.modules.leader.security.LeaderAccessEvaluator;
import phucuong.ht.modules.training.CourseScoreVisibility;
import phucuong.ht.modules.training.enums.WorkflowApprovalStatus;
import phucuong.ht.modules.training.trainingCourse.model.entity.TrainingCourse;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CertificateAccessEvaluatorTest {

    @Test
    void superAdminCannotApproveEvenWhenAuthorityIsPresent() {
        CertificateAccessEvaluator evaluator = new CertificateAccessEvaluator(
                new securityUtils(), mock(phucuong.ht.modules.auth.repository.AccountRepository.class),
                mock(phucuong.ht.modules.certificate.repository.CertificateRepository.class),
                mock(phucuong.ht.modules.leader.repository.LeaderRepository.class),
                new phucuong.ht.modules.training.TrainingWorkflowSupport(), mock(CourseScoreVisibility.class), mock(LeaderAccessEvaluator.class));
        var authentication = new UsernamePasswordAuthenticationToken(
                "super-admin", null,
                List.of(
                        () -> "ROLE_SUPER_ADMIN",
                        () -> "training.certificate.approve.diocese"));

        assertFalse(evaluator.canApprove(authentication, "certificate-1"));
    }

    @Test
    void superAdminCannotRevokeEvenWhenAuthorityIsPresent() {
        CertificateAccessEvaluator evaluator = new CertificateAccessEvaluator(
                new securityUtils(), mock(phucuong.ht.modules.auth.repository.AccountRepository.class),
                mock(phucuong.ht.modules.certificate.repository.CertificateRepository.class),
                mock(phucuong.ht.modules.leader.repository.LeaderRepository.class),
                new phucuong.ht.modules.training.TrainingWorkflowSupport(), mock(CourseScoreVisibility.class), mock(LeaderAccessEvaluator.class));
        var authentication = new UsernamePasswordAuthenticationToken(
                "super-admin", null,
                List.of(
                        () -> "ROLE_SUPER_ADMIN",
                        () -> "training.certificate.revoke.diocese"));

        assertFalse(evaluator.canRevoke(authentication, "certificate-1"));
    }

    @Test
    void deaneryAdminReadsCertificatesOfLeaderInOwnDeaneryRegardlessOfCourseLevel() {
        var accountRepository = mock(phucuong.ht.modules.auth.repository.AccountRepository.class);
        var leaderRepository = mock(phucuong.ht.modules.leader.repository.LeaderRepository.class);
        java.util.UUID deaneryId = java.util.UUID.randomUUID();
        java.util.UUID otherDeaneryId = java.util.UUID.randomUUID();
        java.util.UUID leaderId = java.util.UUID.randomUUID();
        java.util.UUID outsideLeaderId = java.util.UUID.randomUUID();
        org.mockito.Mockito.when(accountRepository.findActiveDeaneryIdByUsername("admin-deanery")).thenReturn(java.util.Optional.of(deaneryId));
        org.mockito.Mockito.when(leaderRepository.findDeaneryIdByLeaderId(leaderId)).thenReturn(java.util.Optional.of(deaneryId));
        org.mockito.Mockito.when(leaderRepository.findDeaneryIdByLeaderId(outsideLeaderId)).thenReturn(java.util.Optional.of(otherDeaneryId));
        CertificateAccessEvaluator evaluator = new CertificateAccessEvaluator(
                new securityUtils(), accountRepository,
                mock(phucuong.ht.modules.certificate.repository.CertificateRepository.class), leaderRepository,
                new phucuong.ht.modules.training.TrainingWorkflowSupport(), mock(CourseScoreVisibility.class), mock(LeaderAccessEvaluator.class));
        var principal = phucuong.ht.modules.auth.model.AuthUserDetails.tokenPrincipal(
                "admin-deanery", null, List.of("ADMIN_DEANERY"), List.of(CertificateAccessEvaluator.LEADER_CERTIFICATE_READ_DEANERY));
        var authentication = new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());

        org.junit.jupiter.api.Assertions.assertTrue(evaluator.canReadLeaderCertificates(authentication, leaderId));
        assertFalse(evaluator.canReadLeaderCertificates(authentication, outsideLeaderId));
        // Không mở menu Chứng nhận: danh sách chứng nhận vẫn cần quyền training.certificate.read.
        assertFalse(evaluator.canList(authentication));
    }

    @Test
    void onlyRejectedAndRevokedCertificatesRequireOwnerOrHigherScopeInLeaderProfile() {
        CourseScoreVisibility visibility = mock(CourseScoreVisibility.class);
        CertificateAccessEvaluator evaluator = new CertificateAccessEvaluator(null, null, null, null, null, visibility, null);
        TrainingCourse course = new TrainingCourse();
        course.setScoreVisible(true);
        Certificate certificate = new Certificate();
        certificate.setCourse(course);

        certificate.setApprovalStatus(WorkflowApprovalStatus.APPROVED);
        assertTrue(evaluator.isVisibleInLeaderProfile(certificate));

        for (WorkflowApprovalStatus status : List.of(WorkflowApprovalStatus.REJECTED, WorkflowApprovalStatus.REVOKED)) {
            certificate.setApprovalStatus(status);
            when(visibility.hasOwnerOrHigherScope(course)).thenReturn(false);
            assertFalse(evaluator.isVisibleInLeaderProfile(certificate));
            when(visibility.hasOwnerOrHigherScope(course)).thenReturn(true);
            assertTrue(evaluator.isVisibleInLeaderProfile(certificate));
        }
    }

    @Test
    void dioceseCanOpenAllStatusesForItsManagedLeaderInADeaneryCourse() {
        var certificates = mock(CertificateRepository.class);
        var leaders = mock(LeaderAccessEvaluator.class);
        var visibility = mock(CourseScoreVisibility.class);
        var evaluator = new CertificateAccessEvaluator(new securityUtils(), null, certificates, null,
                new phucuong.ht.modules.training.TrainingWorkflowSupport(), visibility, leaders);
        var authentication = new UsernamePasswordAuthenticationToken(
                "admin-diocese", null, List.of(() -> "training.certificate.read.diocese"));
        var course = new TrainingCourse();
        course.setDeanery(new Deanery());
        var leader = new Leader();
        leader.setId(UUID.randomUUID());
        var certificate = new Certificate();
        certificate.setCourse(course);
        certificate.setLeader(leader);
        when(certificates.findByCodeWithLeaderAndCourse("CN-01")).thenReturn(Optional.of(certificate));
        when(leaders.canRead(authentication, leader.getId())).thenReturn(true);

        for (var status : List.of(WorkflowApprovalStatus.APPROVED, WorkflowApprovalStatus.PENDING,
                WorkflowApprovalStatus.REJECTED, WorkflowApprovalStatus.REVOKED)) {
            certificate.setApprovalStatus(status);
            when(visibility.hasOwnerOrHigherScope(course)).thenReturn(true);
            assertTrue(evaluator.canRead(authentication, "CN-01"), status.name());
            when(visibility.hasOwnerOrHigherScope(course)).thenReturn(false);
            assertFalse(evaluator.canRead(authentication, "CN-01"), status.name());
        }
    }
}
