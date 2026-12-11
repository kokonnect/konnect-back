package com.example.konnect_backend.domain.user.service;

import com.example.konnect_backend.domain.user.entity.User;
import com.example.konnect_backend.domain.user.entity.status.IdentityType;
import com.example.konnect_backend.global.code.status.ErrorStatus;
import com.example.konnect_backend.global.exception.GeneralException;
import com.example.konnect_backend.global.security.SecurityUtil;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import com.example.konnect_backend.domain.auth.service.AppleTokenService;
import com.example.konnect_backend.domain.user.entity.status.Provider;
import java.util.List;

@Service
@RequiredArgsConstructor
public class AccountDeletionService {

    private final EntityManager entityManager;

    private final TransactionTemplate transactions;
    private final AppleTokenService appleTokens;

    public void deleteCurrentUser() {
        Long id = SecurityUtil.getCurrentUserIdOrNull();
        if (id == null) {
            throw new GeneralException(ErrorStatus.UNAUTHORIZED);
        }
        List<String> tokens = transactions.execute(status -> deleteAccount(id));
        tokens.forEach(appleTokens::revoke);
    }

    private List<String> deleteAccount(Long id) {
        User user = entityManager.find(User.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (user == null) {
            throw new GeneralException(ErrorStatus.USER_NOT_FOUND);
        }

        String childIds = "select c.id from Child c where c.user.id = :id";
        String scheduleOwner = "s.user.id = :id or s.child.id in (" + childIds + ")";
        String scheduleIds = "select s.scheduleId from Schedule s where " + scheduleOwner;
        String scheduleDependent = " where d.user.id = :id or d.schedule.scheduleId in (" + scheduleIds + ")";
        execute("delete from ScheduleAlarm d" + scheduleDependent, id);
        execute("delete from ScheduleRepeat d" + scheduleDependent, id);
        execute("delete from Schedule s where " + scheduleOwner, id);
        execute("delete from Child c where c.user.id = :id", id);

        execute("delete from LlmCallMetadata m where m.requestUuid in " +
                "(select r.requestUuid from AnalysisRequestLog r where r.userId = :id)", id);
        execute("delete from AnalysisHistory h where h.userId = :id or h.requestLogId in " +
                "(select r.id from AnalysisRequestLog r where r.userId = :id)", id);
        execute("delete from AnalysisRequestLog r where r.userId = :id", id);
        entityManager.createQuery("delete from Usage u where u.identityType = :type and u.identityKey = :key")
                .setParameter("type", IdentityType.USER)
                .setParameter("key", id.toString())
                .executeUpdate();

        execute("delete from Notification n where n.user.id = :id", id);
        execute("delete from FcmToken f where f.user.id = :id", id);
        execute("delete from UserGeneratedMessage m where m.user.id = :id", id);
        execute("delete from UserTemplateScrap s where s.user.id = :id", id);
        List<String> tokens = entityManager.createQuery("""
                select a.appleRefreshToken from SocialAccount a
                where a.user.id = :id and a.provider = :provider and a.appleRefreshToken is not null
                """, String.class).setParameter("id", id).setParameter("provider", Provider.APPLE)
                .getResultList();
        execute("delete from SocialAccount a where a.user.id = :id", id);
        execute("update Device d set d.user = null where d.user.id = :id", id);
        entityManager.remove(user);
        return tokens;
    }

    private void execute(String query, Long userId) {
        entityManager.createQuery(query).setParameter("id", userId).executeUpdate();
    }
}
