package com.example.konnect_backend.domain.user.service;

import com.example.konnect_backend.domain.user.entity.Child;
import com.example.konnect_backend.domain.user.entity.Device;
import com.example.konnect_backend.domain.user.entity.User;
import com.example.konnect_backend.domain.schedule.entity.Schedule;
import com.example.konnect_backend.domain.auth.service.AppleTokenService;
import org.springframework.boot.test.mock.mockito.MockBean;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:withdrawal;MODE=MySQL;NON_KEYWORDS=USER,USAGE,COUNT,DATE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(AccountDeletionService.class)
class AccountDeletionServiceTest {
    @MockBean
    AppleTokenService appleTokens;
    @Autowired EntityManager em;
    @Autowired AccountDeletionService service;

    @Test
    void deletesCurrentAccountAndDetachesOnlyItsDevice() {
        User owner = User.builder().build();
        User other = User.builder().build();
        em.persist(owner);
        em.persist(other);
        Child child = Child.builder().user(owner).build();
        em.persist(child);
        Schedule schedule = Schedule.builder().user(owner).child(child).build();
        em.persist(schedule);
        em.persist(Device.builder().deviceUuid("owner-device").user(owner).build());
        em.persist(Device.builder().deviceUuid("other-device").user(other).build());
        em.flush();
        em.clear();

        var context = SecurityContextHolder.getContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(
                owner.getId().toString(), null, List.of()));
        try {
            service.deleteCurrentUser();
            em.flush();
        } finally {
            SecurityContextHolder.clearContext();
        }
        em.clear();

        assertThat(em.find(User.class, owner.getId())).isNull();
        assertThat(em.find(Child.class, child.getId())).isNull();
        assertThat(em.find(Schedule.class, schedule.getScheduleId())).isNull();
        assertThat(em.find(Device.class, "owner-device").getUser()).isNull();
        assertThat(em.find(Device.class, "other-device").getUser().getId()).isEqualTo(other.getId());
    }
}
