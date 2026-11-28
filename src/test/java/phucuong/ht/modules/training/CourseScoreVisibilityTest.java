package phucuong.ht.modules.training;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import phucuong.ht.common.utils.securityUtils;
import phucuong.ht.modules.auth.repository.AccountRepository;
import phucuong.ht.modules.deanery.model.entity.Deanery;
import phucuong.ht.modules.diocese.model.entity.Diocese;
import phucuong.ht.modules.training.trainingCourse.model.entity.TrainingCourse;
import phucuong.ht.modules.training.trainingCourse.security.TrainingCourseAccessEvaluator;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CourseScoreVisibilityTest {

    private final CourseScoreVisibility visibility = new CourseScoreVisibility(null, null);

    @Test
    void scoresAreVisibleWhenCourseEnablesVisibility() {
        TrainingCourse course = new TrainingCourse();
        course.setScoreVisible(Boolean.TRUE);
        assertTrue(visibility.canSeeScores(course));
    }

    @Test
    void scoresAreVisibleOutsideARequestContext() {
        TrainingCourse course = new TrainingCourse();
        course.setScoreVisible(Boolean.FALSE);
        assertTrue(visibility.canSeeScores(course));
    }

    @Test
    void ownerAndHigherScopesAreIndependentOfPublicScoreSetting() {
        AccountRepository accounts = mock(AccountRepository.class);
        CourseScoreVisibility visibility = new CourseScoreVisibility(new securityUtils(), accounts);
        Diocese diocese = new Diocese();
        diocese.setId(UUID.randomUUID());
        Deanery deanery = new Deanery();
        deanery.setId(UUID.randomUUID());
        deanery.setDiocese(diocese);
        TrainingCourse course = new TrainingCourse();
        course.setDeanery(deanery);
        course.setScoreVisible(true);
        when(accounts.findActiveDeaneryIdByUsername("owner")).thenReturn(Optional.of(deanery.getId()));
        when(accounts.findActiveDioceseIdByUsername("higher")).thenReturn(Optional.of(diocese.getId()));
        when(accounts.findActiveDeaneryIdByUsername("other")).thenReturn(Optional.of(UUID.randomUUID()));

        try {
            authenticateAs("parish", "training.course.read.parish");
            assertTrue(visibility.canSeeScores(course));
            assertFalse(visibility.hasOwnerOrHigherScope(course));
            authenticateAs("owner", TrainingCourseAccessEvaluator.READ_DEANERY);
            assertTrue(visibility.hasOwnerOrHigherScope(course));
            authenticateAs("higher", TrainingCourseAccessEvaluator.READ_DIOCESE);
            assertTrue(visibility.hasOwnerOrHigherScope(course));
            authenticateAs("other", TrainingCourseAccessEvaluator.READ_DEANERY);
            assertFalse(visibility.hasOwnerOrHigherScope(course));
        } finally {
            SecurityContextHolder.clearContext();
            CourseScoreVisibility.clearThreadViewer();
        }
    }

    private void authenticateAs(String username, String authority) {
        CourseScoreVisibility.clearThreadViewer();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                username, null, List.of(() -> authority)));
    }
}
