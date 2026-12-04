package phucuong.ht.modules.training.trainingCourse.service;

import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import phucuong.ht.common.excel.ExcelRowData;
import phucuong.ht.common.excel.ExcelSheetData;
import phucuong.ht.common.excel.ExcelWorkbookReader;
import phucuong.ht.common.excel.ImportErrors;
import phucuong.ht.common.excel.ImportSummary;
import phucuong.ht.common.excel.AbstractExcelImporter;
import phucuong.ht.common.excel.AvatarImportCollector;
import phucuong.ht.common.excel.AvatarPlan;
import phucuong.ht.common.excel.AvatarWarning;
import phucuong.ht.common.excel.AvatarZip;
import phucuong.ht.common.excel.DuplicateDecision;
import phucuong.ht.common.excel.ImportDuplicate;
import phucuong.ht.common.excel.ImportOptions;
import phucuong.ht.common.excel.ImportTemplates;
import phucuong.ht.common.excel.job.JobProgress;
import phucuong.ht.common.validation.CommonValidationHelper;
import phucuong.ht.config.CacheNames;
import phucuong.ht.config.EvictCaches;
import phucuong.ht.modules.certificate.model.entity.Certificate;
import phucuong.ht.modules.certificate.repository.CertificateRepository;
import phucuong.ht.modules.leader.model.entity.Leader;
import phucuong.ht.modules.leader.service.LeaderDuplicateMatcher;
import phucuong.ht.modules.leader.service.LeaderImportService;
import phucuong.ht.modules.leaderLevel.service.LeaderLevelService;
import phucuong.ht.modules.parish.model.entity.Parish;
import phucuong.ht.modules.parish.repository.ParishRepository;
import phucuong.ht.modules.leader.repository.LeaderRepository;
import phucuong.ht.modules.training.CourseActivityGuard;
import phucuong.ht.modules.training.TrainingWorkflowSupport;
import phucuong.ht.modules.training.courseParticipation.model.entity.CourseParticipation;
import phucuong.ht.modules.training.courseParticipation.repository.CourseParticipationRepository;
import phucuong.ht.modules.training.courseParticipation.service.CourseParticipationService;
import phucuong.ht.modules.training.enums.CourseFinalResult;
import phucuong.ht.modules.training.enums.CourseResult;
import phucuong.ht.modules.training.enums.ParticipationStatus;
import phucuong.ht.modules.training.enums.WorkflowApprovalStatus;
import phucuong.ht.modules.training.trainingCourse.model.entity.TrainingCourse;
import phucuong.ht.modules.training.trainingCourse.repository.TrainingCourseRepository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Import danh sách tham dự (kèm điểm và kết quả) vào khóa huấn luyện quá khứ. Huynh trưởng được tìm theo email hoặc
 * số điện thoại (đều duy nhất), không dùng mã UUID. Có bất kỳ dòng lỗi nào thì không lưu gì.
 * Học viên Đạt của khóa có cấp độ đạt được được chuyển sang chờ duyệt chứng nhận. Cột "Cấp độ đạt được" (chỉ khóa quá khứ, tùy chọn)
 * chọn cấp độ học viên được thăng khi chứng nhận được duyệt; bỏ trống thì theo cấp độ đạt được của khóa, khóa không có cấp độ đạt được
 * thì cột này bị bỏ qua (không thăng cấp).
 * Khóa thường cũng import được: chỉ gồm huynh trưởng (không có điểm / kết quả), hồ sơ vào thẳng danh sách tham dự (đã duyệt),
 * người import phải là người duyệt đăng ký của đơn vị sở hữu khóa.
 */
@Service
@RequiredArgsConstructor
public class PastCourseParticipantImportService extends AbstractExcelImporter<PastCourseParticipantImportService.Parsed, PastCourseParticipantImportService.ImportRun> {

    public static final String COL_EMAIL = "Email";
    public static final String COL_PHONE = "Số điện thoại";
    public static final String COL_SCORE = "Tổng điểm";
    public static final String COL_RESULT = "Kết quả";
    public static final String COL_REVIEW = "Nhận xét";
    public static final String COL_EXCEPTION_REASON = "Lí do ngoại lệ";
    // Cấp độ học viên đạt được ở khóa quá khứ (tùy chọn): bỏ trống thì theo cấp độ đạt được của khóa.
    public static final String COL_ACHIEVED_LEVEL = "Cấp độ đạt được";
    public static final String COL_TEAM = "Tên đội";
    // Ghi chú đăng ký của hồ sơ (tùy chọn, có thể bỏ trống hoặc không có cột).
    public static final String COL_NOTE = "Ghi chú";
    private static final int MAX_NOTE = 1000;
    private static final int MAX_TEAM_NAME = 150;

    private static final BigDecimal MAX_SCORE = new BigDecimal("1000");

    private final TrainingCourseRepository trainingCourseRepository;
    private final CourseParticipationRepository courseParticipationRepository;
    private final LeaderRepository leaderRepository;
    private final ParishRepository parishRepository;
    private final LeaderImportService leaderImportService;
    private final LeaderDuplicateMatcher duplicateMatcher;
    private final PastTrainingCourseService pastTrainingCourseService;
    private final CourseParticipationService courseParticipationService;
    private final CertificateRepository certificateRepository;
    private final TrainingWorkflowSupport trainingWorkflowSupport;
    private final CourseActivityGuard courseActivityGuard;
    private final CommonValidationHelper commonValidationHelper;
    private final LeaderLevelService leaderLevelService;
    // Khóa hàng khóa huấn luyện: import / xóa học viên / sửa khóa quá khứ chạy tuần tự, không dẫm lên nhau (tuỳ chọn để test đơn vị không cần).
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private phucuong.ht.common.concurrency.EntityLockService entityLockService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private phucuong.ht.common.security.UnitOperationalStatusService unitOperationalStatusService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private phucuong.ht.modules.training.courseInvitation.service.CourseInvitationAutoTrigger invitationAutoTrigger;

    // leader: huynh trưởng đã có hồ sơ; newLeader: thông tin để tạo mới (đúng một trong hai khác null).
    // existingParticipation chỉ có khi import chia đội và huynh trưởng đã thuộc chính khóa đó.
    record Parsed(ExcelRowData row, Leader leader, LeaderImportService.NewLeader newLeader, CourseParticipation existingParticipation, CourseResult result, BigDecimal score, String review,
                          boolean exception, String exceptionReason, String teamName, String note, String avatarFileName, String achievedLevel) {
    }

    @EvictCaches.TrainingCourseData
    @EvictCaches.Analytics
    @EvictCaches.Leaders
    @Transactional
    public ImportSummary importParticipants(String courseCode, java.nio.file.Path file, Authentication authentication, JobProgress progress) {
        return importParticipants(courseCode, file, authentication, progress, false, null);
    }

    /**
     * withTeam = true: import danh sách chia đội của khóa thường. File giống danh sách tham dự nhưng thêm cột "Tên đội", không có sheet Ngoại lệ,
     * mọi hồ sơ vào thẳng danh sách tham dự (đã duyệt đăng ký, không kiểm tra điều kiện của khóa) và gắn đội.
     */
    @EvictCaches.TrainingCourseData
    @EvictCaches.Analytics
    @EvictCaches.Leaders
    @Transactional
    public ImportSummary importParticipants(String courseCode, java.nio.file.Path file, Authentication authentication,
                                            JobProgress progress, boolean withTeam, AvatarZip images) {
        return importParticipants(courseCode, file, authentication, progress, withTeam, images, ImportOptions.NONE);
    }

    /** options có quyết định: lần chạy xử lý các dòng nghi trùng mà người dùng đã xác nhận (chỉ các dòng đó được xử lý). */
    @EvictCaches.TrainingCourseData
    @EvictCaches.Analytics
    @EvictCaches.Leaders
    @Transactional
    public ImportSummary importParticipants(String courseCode, java.nio.file.Path file, Authentication authentication,
                                            JobProgress progress, boolean withTeam, AvatarZip images, ImportOptions options) {
        TrainingCourse course = trainingCourseRepository.findByCodeWithType(courseCode)
                .orElseThrow(() -> commonValidationHelper.notFound("Không tìm thấy khóa huấn luyện " + courseCode));
        boolean past = course.isPast();
        if (withTeam && past) {
            throw commonValidationHelper.validationError("Khóa quá khứ không áp dụng chia đội");
        }
        requireImportAllowed(course, authentication);
        lockCourse(course);
        String actor = commonValidationHelper.requireAuditActor(authentication, "Không xác định được người import danh sách tham dự");
        return runImport(file, progress, new ImportRun(course, past, withTeam, actor, images, options));
    }

    /** Trạng thái của một lần import (service dùng chung nhiều luồng nên không giữ trong field). */
    static final class ImportRun {
        private final TrainingCourse course;
        private final boolean past;
        private final boolean withTeam;
        private final String actor;
        private final AvatarZip images;
        private final ImportOptions options;
        // Dòng nghi trùng với hồ sơ đã có, chờ người dùng xác nhận (không ghi ở lần chạy này).
        private final List<ImportDuplicate> duplicates = new ArrayList<>();
        private final List<AvatarPlan> avatarPlan = new ArrayList<>();
        private final List<AvatarWarning> avatarWarnings = new ArrayList<>();
        // Khóa thường: hồ sơ vào thẳng danh sách tham dự coi như vừa được duyệt (khóa bật tự gửi email sẽ gửi thông tin tham dự).
        private final List<CourseParticipation> directlyApproved = new ArrayList<>();
        private OffsetDateTime now;
        private LocalDate registrationDate;
        private boolean certificateRequired;
        private int newLeaders;
        private int exceptions;
        // Số dòng có điền "Cấp độ đạt được" nhưng khóa không có cấp độ đạt được nên bị bỏ qua (không thăng cấp).
        private int ignoredAchievedLevels;

        ImportRun(TrainingCourse course, boolean past, boolean withTeam, String actor, AvatarZip images, ImportOptions options) {
            this.options = options;
            this.course = course;
            this.past = past;
            this.withTeam = withTeam;
            this.actor = actor;
            this.images = images;
        }
    }

    @Override
    protected List<Parsed> readRows(ExcelWorkbookReader reader, ImportRun run, ImportErrors errors) {
        TrainingCourse course = run.course;
        boolean past = run.past;
        boolean withTeam = run.withTeam;
        ExcelSheetData sheet = reader.firstSheet();
        // Mọi cột đều bắt buộc có trong file, trừ Cấp độ và Nhận xét; khóa thường không có Tổng điểm / Kết quả.
        sheet.requireColumns(errors, COL_PHONE,
                LeaderImportService.COL_HOLY_NAME, LeaderImportService.COL_FULL_NAME, LeaderImportService.COL_BIRTH_DATE,
                LeaderImportService.COL_GENDER, LeaderImportService.COL_DEANERY, LeaderImportService.COL_PARISH);
        if (past) {
            sheet.requireColumns(errors, COL_SCORE, COL_RESULT);
        }
        if (withTeam) {
            sheet.requireColumns(errors, COL_TEAM);
        }
        errors.throwIfAny();
        // Khóa thường có thêm sheet "Ngoại lệ" (huynh trưởng không đủ điều kiện, chờ duyệt đăng ký); sheet này có thể không có hoặc để trống.
        ExcelSheetData exceptionSheet = past || withTeam ? null : reader.sheet(ImportTemplates.EXCEPTION_SHEET);
        if (exceptionSheet != null) {
            exceptionSheet.requireColumns(errors, COL_PHONE, COL_EXCEPTION_REASON,
                    LeaderImportService.COL_HOLY_NAME, LeaderImportService.COL_FULL_NAME, LeaderImportService.COL_BIRTH_DATE,
                    LeaderImportService.COL_GENDER, LeaderImportService.COL_DEANERY, LeaderImportService.COL_PARISH);
            errors.throwIfAny();
        }
        if (sheet.rows().isEmpty() && (exceptionSheet == null || exceptionSheet.rows().isEmpty())) {
            throw commonValidationHelper.validationError("File Excel không có dòng dữ liệu nào");
        }
        return parse(sheet, exceptionSheet, run, errors);
    }

    @Override
    protected void beforeWrite(ImportRun run) {
        TrainingCourse course = run.course;
        run.now = OffsetDateTime.now();
        run.registrationDate = course.getStartDate() != null ? course.getStartDate() : LocalDate.of(course.getHostYear(), 1, 1);
        run.certificateRequired = trainingWorkflowSupport.requiresCertificate(course);
    }

    @Override
    protected void write(Parsed item, ImportRun run) {
        TrainingCourse course = run.course;
        boolean past = run.past;
        String actor = run.actor;
        OffsetDateTime now = run.now;
        LocalDate registrationDate = run.registrationDate;
        boolean certificateRequired = run.certificateRequired;
        List<CourseParticipation> directlyApproved = run.directlyApproved;
        if (item.existingParticipation() != null) {
            // Import chia đội cho phép cập nhật đội của người đã có trong khóa, không động vào trạng thái hay dữ liệu tham dự khác.
            CourseParticipation existing = item.existingParticipation();
            existing.setTeamName(item.teamName());
            existing.setUpdatedAt(now);
            existing.setUpdatedBy(actor);
            return;
        }
        Leader leader = item.leader();
        if (leader == null) {
            // Huynh trưởng chưa có hồ sơ: tạo ngay trong cùng transaction (lỗi ở bất kỳ dòng nào thì rollback cả hồ sơ lẫn danh sách tham dự).
            leader = leaderRepository.save(leaderImportService.buildLeader(item.newLeader(), actor, now));
            run.newLeaders++;
        }
        collectAvatar(item, leader, run);
        CourseParticipation participation = new CourseParticipation();
        participation.setLeader(leader);
        participation.setCourse(course);
        participation.setEligible(Boolean.TRUE);
        participation.setApprovalStatus(WorkflowApprovalStatus.APPROVED);
        participation.setApprovedBy(actor);
        boolean passed = false;
        if (past) {
            participation.setRegistrationDate(registrationDate);
            participation.setTotalScore(item.score());
            participation.setReview(item.review());
            participation.setResult(item.result());
            passed = item.result() == CourseResult.COMPLETED;
            participation.setParticipationStatus(passed ? ParticipationStatus.COMPLETED : ParticipationStatus.ATTENDED);
            if (passed) {
                // Cấp độ đạt được chọn trong file (null: theo cấp độ đạt được của khóa); chỉ có hiệu lực khi chứng nhận được duyệt.
                participation.setTargetLevel(item.achievedLevel());
            }
            if (!passed) {
                participation.setFinalResult(CourseFinalResult.FAILED);
                participation.setCertificateApprovalStatus(WorkflowApprovalStatus.NOT_REQUIRED);
            } else if (certificateRequired) {
                // Chờ duyệt chứng nhận; kết quả chung (Đạt) chốt khi chứng nhận được duyệt.
                participation.setCertificateApprovalStatus(WorkflowApprovalStatus.PENDING);
                participation.setCertificateRequestedAt(now);
            } else {
                participation.setFinalResult(CourseFinalResult.PASSED);
                participation.setCertificateApprovalStatus(WorkflowApprovalStatus.NOT_REQUIRED);
            }
        } else if (item.exception()) {
            // Ngoại lệ: chờ duyệt đăng ký như hồ sơ gửi từ màn Đăng ký (cờ ngoại lệ + lí do), người duyệt chọn cấp độ đạt được khi duyệt.
            run.exceptions++;
            participation.setEligible(Boolean.FALSE);
            participation.setExceptionReason(item.exceptionReason());
            participation.setApprovalStatus(WorkflowApprovalStatus.PENDING);
            participation.setApprovedBy(null);
            participation.setRegistrationDate(LocalDate.now());
            participation.setResult(CourseResult.UNCOMPLETED);
            participation.setParticipationStatus(ParticipationStatus.REGISTERED);
            participation.setParishSubmittedAt(now);
            participation.setCertificateApprovalStatus(WorkflowApprovalStatus.NOT_REQUIRED);
        } else {
            // Khóa thường: vào thẳng danh sách tham dự (như hồ sơ đã duyệt), điểm được chấm sau ở tab Chấm điểm.
            participation.setRegistrationDate(LocalDate.now());
            participation.setResult(CourseResult.UNCOMPLETED);
            participation.setParticipationStatus(ParticipationStatus.ATTENDED);
            participation.setCertificateApprovalStatus(WorkflowApprovalStatus.NOT_REQUIRED);
            participation.setTeamName(item.teamName());
            directlyApproved.add(participation);
        }
        participation.setRegistrationNote(item.note());
        participation.setStatus(Boolean.TRUE);
        participation.setCreatedAt(now);
        participation.setUpdatedAt(now);
        participation.setCreatedBy(actor);
        participation.setUpdatedBy(actor);
        courseParticipationRepository.save(participation);
        if (passed && certificateRequired) {
            courseParticipationService.ensureSuggestedCertificateExists(participation, actor);
        }
    }

    /** Ghi nhận ảnh của dòng vào kế hoạch gắn ảnh: hồ sơ đã có ảnh thì giữ ảnh cũ (chỉ cảnh báo), còn lại đưa vào kế hoạch. */
    private void collectAvatar(Parsed item, Leader leader, ImportRun run) {
        if (item.avatarFileName() == null) {
            return;
        }
        String fullName = item.row().text(LeaderImportService.COL_FULL_NAME);
        if (item.leader() != null && item.leader().getImageAssetId() != null) {
            run.avatarWarnings.add(new AvatarWarning(item.row().number(), fullName, item.avatarFileName(), "Hồ sơ đã có ảnh, giữ ảnh cũ"));
            return;
        }
        AvatarImportCollector.collect(run.images, run.avatarPlan, run.avatarWarnings, item.row().number(), leader.getId(), fullName,
                item.avatarFileName(), leader.getParish().getDeanery().getDiocese().getId());
    }

    @Override
    protected void afterWrite(ImportRun run) {
        if (invitationAutoTrigger != null) {
            invitationAutoTrigger.afterApproved(run.directlyApproved);
        }
    }

    @Override
    protected ImportSummary summarize(int created, ImportRun run) {
        TrainingCourse course = run.course;
        int newLeaders = run.newLeaders;
        int exceptions = run.exceptions;
        String message = run.withTeam ? "Đã import " + created + " học viên đã chia đội vào khóa \"" + course.getCourseName() + "\""
                + (newLeaders > 0 ? ", trong đó tạo mới " + newLeaders + " hồ sơ huynh trưởng" : "")
                : "Đã import " + created + " học viên vào khóa \"" + course.getCourseName() + "\""
                + (exceptions > 0 ? ", trong đó " + exceptions + " hồ sơ ngoại lệ chờ duyệt đăng ký" : "")
                + (newLeaders > 0 ? ", trong đó tạo mới " + newLeaders + " hồ sơ huynh trưởng" : "");
        if (run.ignoredAchievedLevels > 0) {
            message += ". Khóa không có cấp độ đạt được nên cột \"" + COL_ACHIEVED_LEVEL + "\" của " + run.ignoredAchievedLevels + " dòng bị bỏ qua, học viên không được thăng cấp";
        }
        if (!run.duplicates.isEmpty()) {
            message += ". Có " + run.duplicates.size() + " hồ sơ nghi trùng với hồ sơ đã có đang chờ bạn xác nhận";
        }
        return new ImportSummary(created, message, run.avatarPlan, run.avatarWarnings, run.duplicates);
    }

    // Xóa một học viên khỏi khóa quá khứ (sửa nhầm khi import). Học viên đã có chứng nhận được duyệt thì phải thu hồi trước.
    // Khác khóa thường: ở khóa quá khứ hồ sơ được xóa hẳn (không có luồng duyệt lại), kèm chứng nhận đề xuất chưa duyệt.
    @EvictCaches.TrainingCourseData
    @EvictCaches.Analytics
    @Transactional
    public void removeParticipant(String courseCode, String participationId, Authentication authentication) {
        TrainingCourse course = trainingCourseRepository.findByCodeWithType(courseCode)
                .orElseThrow(() -> commonValidationHelper.notFound("Không tìm thấy khóa huấn luyện " + courseCode));
        pastTrainingCourseService.requirePastCourseOfActor(course, authentication);
        lockCourse(course);
        courseActivityGuard.requireCourseEnabled(course);
        CourseParticipation participation = courseParticipationRepository.findByIdWithLeaderAndCourse(participationId)
                .filter(item -> item.getCourse() != null && courseCode.equals(item.getCourse().getCourseCode()))
                .orElseThrow(() -> commonValidationHelper.notFound("Không tìm thấy hồ sơ tham dự " + participationId + " trong khóa này"));
        java.util.Optional<Certificate> certificate = certificateRepository.findByLeaderIdAndCourseCode(participation.getLeader().getId(), courseCode);
        if (participation.getCertificateApprovalStatus() == WorkflowApprovalStatus.APPROVED
                || certificate.map(item -> item.getApprovalStatus() == WorkflowApprovalStatus.APPROVED || item.getApprovalStatus() == WorkflowApprovalStatus.REVOKED).orElse(false)) {
            throw commonValidationHelper.conflict("Học viên đã có chứng nhận được duyệt nên không xóa được khỏi khóa");
        }
        certificate.ifPresent(certificateRepository::delete);
        courseParticipationRepository.delete(participation);
    }

    // Kiểm tra nhanh lúc tạo job (đúng khóa quá khứ của giáo phận mình, khóa còn bật) để báo lỗi ngay thay vì đợi job chạy.
    @Transactional(readOnly = true)
    public void precheck(String courseCode, Authentication authentication) {
        precheck(courseCode, authentication, false);
    }

    @Transactional(readOnly = true)
    public void precheck(String courseCode, Authentication authentication, boolean withTeam) {
        TrainingCourse course = trainingCourseRepository.findByCodeWithType(courseCode)
                .orElseThrow(() -> commonValidationHelper.notFound("Không tìm thấy khóa huấn luyện " + courseCode));
        if (withTeam && course.isPast()) {
            throw commonValidationHelper.validationError("Khóa quá khứ không áp dụng chia đội");
        }
        requireImportAllowed(course, authentication);
    }

    // Khóa quá khứ: đúng đơn vị của tài khoản có quyền create_past. Khóa thường: người duyệt đăng ký của đơn vị sở hữu khóa,
    // khóa còn hoạt động và chưa kết thúc.
    private void requireImportAllowed(TrainingCourse course, Authentication authentication) {
        if (course.isPast()) {
            pastTrainingCourseService.requirePastCourseOfActor(course, authentication);
            courseActivityGuard.requireCourseEnabled(course);
            return;
        }
        courseActivityGuard.requireActive(course);
        courseActivityGuard.requireNotEnded(course);
        courseActivityGuard.requireNotStarted(course, "nhập Excel thêm vào danh sách tham dự");
        if (!courseParticipationService.canApproveCourse(course, authentication)) {
            throw commonValidationHelper.forbidden("Không có quyền nhập danh sách tham dự cho khóa huấn luyện này");
        }
    }

    private void lockCourse(TrainingCourse course) {
        if (entityLockService != null) {
            entityLockService.lock(course);
        }
    }

    private List<Parsed> parse(ExcelSheetData sheet, ExcelSheetData exceptionSheet, ImportRun run, ImportErrors errors) {
        TrainingCourse course = run.course;
        boolean past = run.past;
        boolean withTeam = run.withTeam;
        // Gộp dòng của cả hai sheet để tra cứu huynh trưởng / chỉ mục giáo xứ / cấp độ đúng một lần cho cả file.
        // Lần chạy xử lý quyết định trùng chỉ giữ các dòng đã có quyết định.
        List<ExcelRowData> allRows = new ArrayList<>(run.options.filter(sheet.rows()));
        int mainCount = allRows.size();
        if (exceptionSheet != null) {
            allRows.addAll(run.options.filter(exceptionSheet.rows()));
        }
        LeaderLevelService.LevelOrder courseLevels = withTeam ? null : leaderLevelService.order(trainingWorkflowSupport.dioceseIdOf(course));
        // Cấp độ đạt được của khóa: không có (hoặc "chưa có cấp") thì khóa không thăng cấp, cột "Cấp độ đạt được" bị bỏ qua.
        String courseLevel = trainingWorkflowSupport.certificateLevelFor(course).filter(level -> !LeaderLevelService.NONE.equals(level)).orElse(null);
        // Tra cứu huynh trưởng một lần cho cả file.
        Set<String> emails = new HashSet<>();
        Set<String> phones = new HashSet<>();
        Set<LocalDate> birthDates = new HashSet<>();
        for (ExcelRowData row : allRows) {
            String email = row.text(COL_EMAIL);
            if (email != null) {
                emails.add(email.toLowerCase(Locale.ROOT));
            }
            String phone = row.phone(COL_PHONE);
            if (phone != null) {
                phones.add(phone);
            }
            LocalDate birthDate = row.date(new ImportErrors(), LeaderImportService.COL_BIRTH_DATE, false);
            if (birthDate != null) {
                birthDates.add(birthDate);
            }
        }
        Map<String, Leader> byEmail = new HashMap<>();
        for (Leader leader : leaderRepository.findAllByEmailsIgnoreCase(emails)) {
            byEmail.put(leader.getEmail().toLowerCase(Locale.ROOT), leader);
        }
        // Đối chiếu danh tính (tên thánh, họ tên, ngày sinh, giáo xứ) với số điện thoại của từng dòng: cùng người / trùng số điện thoại / nghi trùng / người mới.
        LeaderDuplicateMatcher.Index existing = duplicateMatcher.load(phones, birthDates);
        Map<UUID, CourseParticipation> alreadyInCourse = new HashMap<>();
        for (CourseParticipation existingParticipation : courseParticipationRepository.findAllByCourseCode(course.getCourseCode())) {
            if (existingParticipation.getLeader() != null) {
                alreadyInCourse.put(existingParticipation.getLeader().getId(), existingParticipation);
            }
        }
        // Giáo hạt / giáo xứ phải có sẵn trong hệ thống; giáo xứ ngoài giáo hạt (khóa giáo hạt) hoặc giáo phận (khóa giáo phận) của khóa bị báo ở parishProblems.
        LeaderImportService.ParishIndex parishIndex = leaderImportService.indexParishes(parishRepository.findAllWithDeaneryAndDiocese());
        Map<UUID, String> parishProblems = new HashMap<>();
        Map<UUID, LeaderLevelService.LevelOrder> levelCache = new HashMap<>();
        Set<String> plannedEmails = new HashSet<>();
        Set<String> plannedPhones = new HashSet<>();

        List<Parsed> result = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (int rowIndex = 0; rowIndex < allRows.size(); rowIndex++) {
            ExcelRowData row = allRows.get(rowIndex);
            boolean exceptionRow = rowIndex >= mainCount;
            int before = errorCount(errors);
            String phone = row.phone(COL_PHONE);
            Leader leader = null;
            LeaderImportService.NewLeader newLeader = null;
            CourseParticipation existingParticipation = null;
            // Hồ sơ nghi trùng chờ xác nhận: dòng vẫn được kiểm tra đủ các cột nhưng chưa ghi.
            ImportDuplicate pendingDuplicate = null;
            if (phone == null) {
                // Số điện thoại là thông tin tối thiểu để đối chiếu / tạo huynh trưởng.
                row.error(errors, COL_PHONE, "Bắt buộc nhập");
            } else {
                // Mọi dòng đều phải nhập đủ thông tin huynh trưởng (kể cả khi đã có hồ sơ); thông tin trong dòng chỉ để đối chiếu, không dùng để sửa hồ sơ đã có.
                LeaderImportService.NewLeader data = leaderImportService.parseNewLeader(row, errors, parishIndex,
                        parish -> parishProblems.computeIfAbsent(parish.getId(), id -> parishProblem(parish, course)), levelCache);
                if (data != null) {
                    Leader emailOwner = data.email() == null ? null : byEmail.get(data.email().toLowerCase(Locale.ROOT));
                    LeaderDuplicateMatcher.Match match = duplicateMatcher.classify(
                            new LeaderDuplicateMatcher.Identity(data.holyName(), data.fullName(), data.birthDate(), data.parish().getId()), phone, existing);
                    switch (match.kind()) {
                        case SAME_PERSON -> leader = existingLeaderOrEmailError(match.leader(), emailOwner, row, errors);
                        case PHONE_CONFLICT -> row.error(errors, COL_PHONE, LeaderImportService.PHONE_CONFLICT_MESSAGE);
                        case POSSIBLE_DUPLICATE -> {
                            DuplicateDecision decision = run.options.decisionFor(row);
                            Leader chosen = decision == null ? null : match.candidate(decision.sameLeaderId());
                            if (decision != null && decision.sameLeaderId() == null) {
                                // Người dùng xác nhận là hai người khác nhau: tạo hồ sơ mới.
                                newLeader = planNewLeaderOrEmailError(row, errors, data, emailOwner, plannedEmails, plannedPhones);
                            } else if (chosen != null) {
                                // Người dùng xác nhận là người đã có: chỉ thêm hồ sơ đó vào khóa.
                                leader = existingLeaderOrEmailError(chosen, emailOwner, row, errors);
                            } else if (emailOwner != null && match.candidate(emailOwner.getId()) == null) {
                                // Email đã thuộc về huynh trưởng khác (không phải hồ sơ nghi trùng): báo lỗi như trùng số điện thoại.
                                row.error(errors, COL_EMAIL, "Email đã tồn tại trong hệ thống ở một huynh trưởng khác");
                            } else {
                                // Chưa có quyết định: giữ lại chờ xác nhận, vẫn đăng ký số điện thoại / email để bắt trùng trong file.
                                if (planNewLeader(row, errors, data, plannedEmails, plannedPhones) != null) {
                                    pendingDuplicate = leaderImportService.describeDuplicate(row, data.holyName(), data.fullName(), data.birthDate(),
                                            data.parish(), phone, match);
                                }
                            }
                        }
                        case NEW -> newLeader = planNewLeaderOrEmailError(row, errors, data, emailOwner, plannedEmails, plannedPhones);
                    }
                }
            }
            if (leader != null) {
                if (!leaderInCourseScope(leader, course)) {
                    row.error(errors, COL_EMAIL + " / " + COL_PHONE, course.getDeanery() != null
                            ? "Huynh trưởng không thuộc giáo hạt của khóa" : "Huynh trưởng không thuộc giáo phận của khóa");
                } else if (alreadyInCourse.containsKey(leader.getId())) {
                    if (withTeam) {
                        existingParticipation = alreadyInCourse.get(leader.getId());
                        if (!seen.add(leader.getId())) {
                            row.error(errors, COL_EMAIL + " / " + COL_PHONE, "Huynh trưởng xuất hiện nhiều lần trong file");
                        }
                    } else {
                        row.error(errors, COL_EMAIL + " / " + COL_PHONE, "Huynh trưởng đã có hồ sơ đăng ký / tham dự của khóa");
                    }
                } else if (!seen.add(leader.getId())) {
                    row.error(errors, COL_EMAIL + " / " + COL_PHONE, "Huynh trưởng xuất hiện nhiều lần trong file");
                }
            }
            CourseResult courseResult = null;
            BigDecimal score = null;
            String review = null;
            if (past) {
                courseResult = parseResult(row, errors);
                score = row.decimal(errors, COL_SCORE, true);
                if (score != null && (score.signum() < 0 || score.compareTo(MAX_SCORE) > 0)) {
                    row.error(errors, COL_SCORE, "Điểm phải từ 0 đến " + MAX_SCORE.toPlainString());
                }
                review = row.text(COL_REVIEW);
                if (review != null && review.length() > 2000) {
                    row.error(errors, COL_REVIEW, "Nhận xét tối đa 2000 ký tự");
                }
            }
            String note = row.text(COL_NOTE);
            if (note != null && note.length() > MAX_NOTE) {
                row.error(errors, COL_NOTE, "Ghi chú tối đa " + MAX_NOTE + " ký tự");
            }
            // Ảnh đi kèm file Excel áp dụng cho khóa thường, khóa quá khứ và import chia đội.
            String avatarFileName = row.text(LeaderImportService.COL_AVATAR_FILE);
            if (avatarFileName != null && avatarFileName.length() > 255) {
                row.error(errors, LeaderImportService.COL_AVATAR_FILE, "Tên file ảnh tối đa 255 ký tự");
            }
            String exceptionReason = null;
            String teamName = null;
            if (withTeam) {
                teamName = row.requiredText(errors, COL_TEAM);
                if (teamName != null && teamName.length() > MAX_TEAM_NAME) {
                    row.error(errors, COL_TEAM, "Tên đội tối đa " + MAX_TEAM_NAME + " ký tự");
                }
            }
            if (!past && !withTeam) {
                if (exceptionRow) {
                    exceptionReason = row.requiredText(errors, COL_EXCEPTION_REASON);
                }
                // Phân loại theo điều kiện của khóa: sheet chính chỉ nhận người đủ điều kiện, sheet Ngoại lệ chỉ nhận người chưa đủ (giống màn Đăng ký).
                // Dòng nghi trùng chưa rõ là ai nên để lần xử lý sau khi người dùng xác nhận mới phân loại.
                if (errorCount(errors) == before && (leader != null || newLeader != null)) {
                    String level = leader != null ? leader.getLeaderLevel() : newLeader.level();
                    boolean eligible = courseParticipationService.isEligible(level,
                            leader != null ? leader.getBirthDate() : newLeader.birthDate(), leader != null ? leader.getId() : null, course);
                    if (!exceptionRow && !eligible) {
                        row.error(errors, COL_EMAIL + " / " + COL_PHONE, "Huynh trưởng không đủ điều kiện của khóa, hãy đưa vào sheet \"" + ImportTemplates.EXCEPTION_SHEET + "\"");
                    } else if (exceptionRow && eligible) {
                        row.error(errors, COL_EMAIL + " / " + COL_PHONE, "Huynh trưởng đã đủ điều kiện của khóa, hãy đưa vào sheet \"" + ImportTemplates.PARTICIPANTS_SHEET + "\"");
                    } else if (exceptionRow && courseParticipationService.exceedsNearestAchievedLevel(level, course, courseLevels)) {
                        row.error(errors, COL_EMAIL + " / " + COL_PHONE, "Huynh trưởng có cấp độ cao hơn cấp độ đạt được gần nhất của loại khóa nên không thể là ngoại lệ");
                    }
                }
            }
            String achievedLevel = past ? parseAchievedLevel(row, errors, run, courseLevels, courseLevel) : null;
            if (errorCount(errors) != before || (past && courseResult == null)) {
                continue;
            }
            if (leader != null || newLeader != null) {
                result.add(new Parsed(row, leader, newLeader, existingParticipation, courseResult, score, review, exceptionRow, exceptionReason, teamName, note, avatarFileName,
                        achievedLevel));
            } else if (pendingDuplicate != null) {
                run.duplicates.add(pendingDuplicate);
            }
        }
        return result;
    }

    /**
     * Cột "Cấp độ đạt được" của khóa quá khứ (tùy chọn): trả về mã cấp đã chọn, hoặc null nếu bỏ trống (theo cấp độ đạt được của khóa) / khóa không thăng cấp.
     * Khóa không có cấp độ đạt được: giá trị bị bỏ qua (không lỗi, không thăng cấp). Ngược lại cấp phải có trong danh mục và không cao hơn cấp của khóa;
     * không bắt buộc cao hơn cấp hiện tại vì khóa quá khứ chỉ ghi lịch sử (cấp hiện tại chỉ tăng nếu cấp mới cao hơn).
     */
    private String parseAchievedLevel(ExcelRowData row, ImportErrors errors, ImportRun run, LeaderLevelService.LevelOrder levels, String courseLevel) {
        String text = row.text(COL_ACHIEVED_LEVEL);
        if (text == null) {
            return null;
        }
        if (courseLevel == null) {
            run.ignoredAchievedLevels++;
            return null;
        }
        String code = LeaderImportService.levelCodeOf(text, levels);
        if (code == null) {
            row.error(errors, COL_ACHIEVED_LEVEL, "Cấp độ \"" + text + "\" không có trong danh mục cấp độ của giáo phận");
            return null;
        }
        if (LeaderLevelService.NONE.equals(code)) {
            row.error(errors, COL_ACHIEVED_LEVEL, "Cấp độ đạt được phải là một cấp cụ thể, không chọn \"" + levels.nameOf(code) + "\"");
            return null;
        }
        String problem = LeaderLevelService.achievableProblem(levels, code, null, courseLevel, false);
        if (problem != null) {
            row.error(errors, COL_ACHIEVED_LEVEL, problem);
            return null;
        }
        return code;
    }

    // Người đã có hồ sơ (cùng danh tính): email của dòng nếu đã thuộc về huynh trưởng khác thì báo lỗi; ngược lại dùng hồ sơ đã có.
    private Leader existingLeaderOrEmailError(Leader leader, Leader emailOwner, ExcelRowData row, ImportErrors errors) {
        if (emailOwner != null && !emailOwner.getId().equals(leader.getId())) {
            row.error(errors, COL_EMAIL, "Email đã tồn tại trong hệ thống ở một huynh trưởng khác");
            return null;
        }
        return leader;
    }

    private LeaderImportService.NewLeader planNewLeaderOrEmailError(ExcelRowData row, ImportErrors errors, LeaderImportService.NewLeader data,
                                                                    Leader emailOwner, Set<String> plannedEmails, Set<String> plannedPhones) {
        if (emailOwner != null) {
            row.error(errors, COL_EMAIL, "Email đã tồn tại trong hệ thống");
            return null;
        }
        return planNewLeader(row, errors, data, plannedEmails, plannedPhones);
    }

    // Huynh trưởng mới được tạo từ dòng này; cùng một huynh trưởng mới xuất hiện ở hai dòng của file (cùng email hoặc cùng số điện thoại) thì báo lỗi.
    private LeaderImportService.NewLeader planNewLeader(ExcelRowData row, ImportErrors errors, LeaderImportService.NewLeader data,
                                                        Set<String> plannedEmails, Set<String> plannedPhones) {
        if ((data.email() != null && !plannedEmails.add(data.email().toLowerCase(Locale.ROOT))) || (data.phone() != null && !plannedPhones.add(data.phone()))) {
            row.error(errors, COL_EMAIL + " / " + COL_PHONE, "Huynh trưởng xuất hiện nhiều lần trong file");
            return null;
        }
        return data;
    }

    private String parishProblem(Parish parish, TrainingCourse course) {
        if (!parishInCourseScope(parish, course)) {
            return course.getDeanery() != null ? "Giáo xứ không thuộc giáo hạt của khóa" : "Giáo xứ không thuộc giáo phận của khóa";
        }
        return operationalProblem(parish);
    }

    // Chuỗi rỗng nghĩa là giáo xứ đang hoạt động; ngược lại là lý do không tạo được huynh trưởng trong giáo xứ này.
    private String operationalProblem(Parish parish) {
        if (unitOperationalStatusService == null) {
            return "";
        }
        try {
            unitOperationalStatusService.requireUnitOperational(phucuong.ht.common.enums.UnitType.PARISH, parish.getId());
            return "";
        } catch (phucuong.ht.common.exception.ApiException exception) {
            return exception.getMessage() == null ? "Giáo xứ đang bị khóa" : exception.getMessage();
        }
    }

    // Khóa giáo hạt: huynh trưởng / giáo xứ phải thuộc giáo hạt của khóa; khóa giáo phận: thuộc giáo phận của khóa.
    private boolean parishInCourseScope(Parish parish, TrainingCourse course) {
        if (parish.getDeanery() == null) {
            return false;
        }
        if (course.getDeanery() != null) {
            return course.getDeanery().getId().equals(parish.getDeanery().getId());
        }
        return course.getDiocese() != null && parish.getDeanery().getDiocese() != null
                && course.getDiocese().getId().equals(parish.getDeanery().getDiocese().getId());
    }

    private boolean leaderInCourseScope(Leader leader, TrainingCourse course) {
        return leader.getParish() != null && parishInCourseScope(leader.getParish(), course);
    }

    private CourseResult parseResult(ExcelRowData row, ImportErrors errors) {
        String text = row.requiredText(errors, COL_RESULT);
        if (text == null) {
            return null;
        }
        String normalized = ExcelWorkbookReader.normalize(text);
        return switch (normalized) {
            case "dat", "hoan thanh", "passed", "pass" -> CourseResult.COMPLETED;
            case "khong dat", "chua dat", "chua hoan thanh", "truot", "failed", "fail" -> CourseResult.UNCOMPLETED;
            default -> {
                row.error(errors, COL_RESULT, "Kết quả phải là \"Đạt\" hoặc \"Không đạt\"");
                yield null;
            }
        };
    }

    // Số lỗi hiện có; dùng để biết dòng đang xử lý có phát sinh lỗi mới hay không.
    private int errorCount(ImportErrors errors) {
        return errors.count();
    }
}
