package phucuong.ht.modules.leader.repository;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.context.annotation.Import;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import phucuong.ht.common.repository.BaseSearchRequest;
import phucuong.ht.modules.deanery.model.entity.Deanery;
import phucuong.ht.modules.diocese.model.entity.Diocese;
import phucuong.ht.modules.leader.model.entity.Leader;
import phucuong.ht.modules.leader.model.enums.LeaderGender;
import phucuong.ht.modules.parish.model.ParishUnitNames;
import phucuong.ht.modules.parish.model.entity.Parish;
import phucuong.ht.modules.parish.model.enums.ParishUnitType;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

@DataJpaTest(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create",
        "logging.level.org.hibernate=INFO",
        "logging.level.org.hibernate.orm=INFO",
        "logging.level.org.hibernate.SQL=OFF",
        "logging.level.org.hibernate.orm.jdbc.bind=OFF"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers
@Import(LeaderRepository.class)
@Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
class LeaderRepositoryParishFetchTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    EntityManager entityManager;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    LeaderRepository repository;

    @Test
    void leaderProfileSearchCanMapSubParishAfterRepositoryQueries() {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        UUID leaderId = transaction.execute(status -> {
            Diocese diocese = new Diocese();
            diocese.setName("Giáo phận thử nghiệm");
            diocese.setUnionName("Liên đoàn thử nghiệm");
            audit(diocese);
            entityManager.persist(diocese);

            Deanery deanery = new Deanery();
            deanery.setName("Giáo hạt thử nghiệm");
            deanery.setDiocese(diocese);
            audit(deanery);
            entityManager.persist(deanery);

            Parish parent = new Parish();
            parent.setName("Giáo xứ mẹ");
            parent.setDeanery(deanery);
            audit(parent);
            entityManager.persist(parent);

            Parish subParish = new Parish();
            subParish.setName("Giáo họ con");
            subParish.setDeanery(deanery);
            subParish.setUnitType(ParishUnitType.GIAO_HO);
            subParish.setParentParish(parent);
            audit(subParish);
            entityManager.persist(subParish);

            Leader leader = new Leader();
            leader.setHolyName("Phêrô");
            leader.setFirstName("An");
            leader.setLastName("Nguyễn");
            leader.setBirthDate(LocalDate.of(2000, 1, 1));
            leader.setGender(LeaderGender.NAM);
            leader.setLeaderLevel("HT_XU");
            leader.setParish(subParish);
            audit(leader);
            entityManager.persist(leader);
            entityManager.flush();
            return leader.getId();
        });

        BaseSearchRequest request = new BaseSearchRequest();
        request.setSearch("Nguyễn An");
        request.setSearchFields(java.util.List.of(
                "lastName+firstName", "holyName", "email", "phoneNumber", "parish.name", "parish.deanery.name"
        ));

        org.springframework.data.domain.Page<Leader> searchResult = repository.findAll(request);
        org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of(leaderId),
                searchResult.getContent().stream().map(Leader::getId).toList());

        Leader listResult = repository.findAllByIdsWithParish(
                searchResult.getContent().stream().map(Leader::getId).toList()
        ).getFirst();
        org.junit.jupiter.api.Assertions.assertEquals("Giáo họ con", ParishUnitNames.of(listResult.getParish()).subUnitName());
        Leader detailResult = repository.findByIdWithParish(leaderId).orElseThrow();
        org.junit.jupiter.api.Assertions.assertEquals("Giáo xứ mẹ", ParishUnitNames.of(detailResult.getParish()).parishName());
    }

    private static void audit(phucuong.ht.common.model.BaseModel entity) {
        entity.setStatus(true);
        entity.setCreatedAt(OffsetDateTime.now());
        entity.setUpdatedAt(OffsetDateTime.now());
    }
}
