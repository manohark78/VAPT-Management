package com.company.vapt.user.service;

import com.company.vapt.audit.service.AuditService;
import com.company.vapt.common.exception.ResourceNotFoundException;
import com.company.vapt.common.exception.ValidationException;
import com.company.vapt.user.dto.request.AssignScopeRequest;
import com.company.vapt.user.dto.response.AuthUserDto;
import com.company.vapt.user.dto.request.CreateUserRequest;
import com.company.vapt.user.dto.response.AdminCreatedUserDto;
import com.company.vapt.user.dto.response.UserScopeDto;
import com.company.vapt.user.domain.AppUser;
import com.company.vapt.user.domain.UserScope;
import com.company.vapt.user.repository.AppUserRepository;
import com.company.vapt.user.repository.UserScopeRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.company.vapt.enrichment.service.TargetClassifier;
import com.company.vapt.report.domain.ReportType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.time.Instant;
import java.util.stream.Collectors;

@Service
public class UserScopeService {

    private static final Logger log = LoggerFactory.getLogger(UserScopeService.class);

    private final AppUserRepository userRepository;
    private final UserScopeRepository userScopeRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;
    private final AccountActivationService activationService;
    private final JdbcTemplate jdbc;
    private final TargetClassifier targets;
    private final org.springframework.context.ApplicationEventPublisher events;
    public record MappedOwnerCreated(long id, String email) {}
    @Value("${vapt.security.allowed-email-domain:transunion.com}") private String allowedEmailDomain;

    public UserScopeService(AppUserRepository userRepository,
                            UserScopeRepository userScopeRepository,
                            PasswordEncoder passwordEncoder,
                            AuditService auditService,
                            AccountActivationService activationService,
                            JdbcTemplate jdbc, TargetClassifier targets, org.springframework.context.ApplicationEventPublisher events) {
        this.userRepository = userRepository;
        this.userScopeRepository = userScopeRepository;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
        this.activationService = activationService;
        this.jdbc = jdbc;
        this.targets = targets;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public List<AuthUserDto> getAllUsers() {
        return userRepository.findAll().stream()
                .map(this::mapUserToDto)
                .collect(Collectors.toList());
    }

    @Transactional
    public AdminCreatedUserDto createUser(CreateUserRequest request, String adminActorId) {
        String normalizedEmail = request.getEmail().trim().toLowerCase(java.util.Locale.ROOT);
        if(!normalizedEmail.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$"))
            throw new ValidationException("Enter a valid company email address");
        String domain=allowedEmailDomain==null?"":allowedEmailDomain.trim().toLowerCase(java.util.Locale.ROOT);
        if (!domain.isBlank() && !normalizedEmail.endsWith("@"+domain))
            throw new ValidationException("Use a company email address ending in @"+domain);
        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new ValidationException("User already exists with email: " + normalizedEmail);
        }

        byte[] randomPassword=new byte[48]; new java.security.SecureRandom().nextBytes(randomPassword);
        String passwordHash = passwordEncoder.encode(java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(randomPassword));
        AppUser user = new AppUser(
                normalizedEmail,
                passwordHash,
                request.getFullName().trim(),
                request.getRole()==null?"USER":request.getRole(),
                "PENDING"
        );

        AppUser saved = userRepository.save(user);
        auditService.record(adminActorId, "ADMIN", "USER_CREATE", "USER", String.valueOf(saved.getId()),
                "Created user: " + normalizedEmail + " with role: " + saved.getRole());
        log.info("Admin {} created pending user account id={}", adminActorId, saved.getId());
        AccountActivationService.IssuedToken token=activationService.issue(saved,adminActorId);
        return new AdminCreatedUserDto(mapUserToDto(saved),token.activationPath(),token.expiresAt());
    }

    @Transactional(readOnly=true)
    public boolean hasFindingAccess(Long userId, String section, java.util.UUID findingId) {
        String table = com.company.vapt.report.domain.ReportType.valueOf(section).name() + "_finding";
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from " + table
                + " f where f.id=? and f.lifecycle_state<>'WITHDRAWN' and "
                + FindingScope.predicate("f","?","?") + ")", Boolean.class, findingId, userId, userId));
    }

    /** Creates regular pending accounts for valid, CMDB-mapped associate emails. */
    @Transactional
    public int provisionMappedOwnerUsers(List<String> mappedEmails) {
        if (mappedEmails == null || mappedEmails.isEmpty()) return 0;
        int created = 0;
        String domain=allowedEmailDomain==null?"":allowedEmailDomain.trim().toLowerCase(java.util.Locale.ROOT);
        for (String candidate : mappedEmails) {
            if (candidate == null) continue;
            String email=candidate.trim().toLowerCase(java.util.Locale.ROOT);
            if (!email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$") || email.equals("unidentified")) continue;
            if (!domain.isBlank() && !email.endsWith("@"+domain)) continue;
            if (userRepository.findByEmail(email).isPresent()) continue;
            byte[] randomPassword=new byte[48]; new java.security.SecureRandom().nextBytes(randomPassword);
            String passwordHash=passwordEncoder.encode(java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(randomPassword));
            java.sql.Timestamp now=java.sql.Timestamp.from(Instant.now());
            List<Long> ids=jdbc.query("insert into app_user(email,password_hash,full_name,role,status,created_at,updated_at) "
                            + "values(?,?,?,'USER','PENDING',?,?) on conflict(email) do nothing returning id",
                    (rs,row)->rs.getLong(1),email,passwordHash,email,now,now);
            if (ids.isEmpty()) continue;
            auditService.record("SYSTEM","SYSTEM","OWNER_USER_AUTO_PROVISION","USER",String.valueOf(ids.get(0)),
                    "Created a pending regular account from a CMDB owner email mapping");
            events.publishEvent(new MappedOwnerCreated(ids.getFirst(), email));
            created++;
        }
        return created;
    }

    @Transactional
    public AdminCreatedUserDto issueActivation(Long userId,String adminActorId) {
        AppUser user=userRepository.findById(userId).orElseThrow(()->new ResourceNotFoundException("AppUser",String.valueOf(userId)));
        AccountActivationService.IssuedToken token=activationService.issue(user,adminActorId);
        return new AdminCreatedUserDto(mapUserToDto(user),token.activationPath(),token.expiresAt());
    }

    @Transactional
    public UserScopeDto assignScope(Long userId, AssignScopeRequest request, String adminActorId) {
        AppUser user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("AppUser", String.valueOf(userId)));

        String ip = request.getIpAddress() != null && !request.getIpAddress().isBlank()
                ? request.getIpAddress().trim() : null;
        String app = request.getApplicationName() != null && !request.getApplicationName().isBlank()
                ? request.getApplicationName().trim() : null;

        if (ip == null && app == null) {
            throw new ValidationException("At least an IP address or an application name must be provided to define a scope");
        }

        if (ip != null) {
            if (ip.length() > 45 || !ip.matches("[0-9A-Fa-f:.]+") || !"IP".equals(targets.classify(ip))) {
                throw new ValidationException("Enter a valid IPv4 or IPv6 address.");
            }
            if (!knownScopeValue(ip, true)) {
                throw new ValidationException("IP address not found in active CMDB or report findings. Check the exact address.");
            }
        }
        if (app != null && (app.length() > 1000 || app.chars().anyMatch(Character::isISOControl)
                || !knownScopeValue(app, false))) {
            throw new ValidationException("Enter an application name from active CMDB or report findings.");
        }

        UserScope scope = new UserScope(user, ip, app);
        UserScope saved = userScopeRepository.save(scope);

        auditService.record(adminActorId, "ADMIN", "USER_SCOPE_ASSIGN", "USER_SCOPE", String.valueOf(saved.getId()),
                "Assigned scope [IP=" + ip + ", App=" + app + "] to user: " + user.getEmail());
        log.info("Assigned scope [IP={}, App={}] to user: {}", ip, app, user.getEmail());

        return new UserScopeDto(saved.getId(), saved.getIpAddress(), saved.getApplicationName());
    }

    @Transactional(readOnly = true)
    public List<UserScopeDto> getUserScopes(Long userId) {
        if (!userRepository.existsById(userId)) {
            throw new ResourceNotFoundException("AppUser", String.valueOf(userId));
        }

        return userScopeRepository.findByUserId(userId).stream()
                .map(s -> new UserScopeDto(s.getId(), s.getIpAddress(), s.getApplicationName()))
                .collect(Collectors.toList());
    }

    @Transactional
    public void removeScope(Long scopeId, String adminActorId) {
        UserScope scope = userScopeRepository.findById(scopeId)
                .orElseThrow(() -> new ResourceNotFoundException("UserScope", String.valueOf(scopeId)));

        Long userId = scope.getUser().getId();
        userScopeRepository.delete(scope);

        auditService.record(adminActorId, "ADMIN", "USER_SCOPE_DELETE", "USER_SCOPE", String.valueOf(scopeId),
                "Removed scope ID " + scopeId + " from user ID " + userId);
        log.info("Admin {} removed scope ID {} from user ID {}", adminActorId, scopeId, userId);
    }

    // Explicit IP and application grants are additive. Check each independently
    // against published findings or the currently active inventory before granting.
    private boolean knownScopeValue(String value, boolean ip) {
        String column = ip ? "ip_address" : "application_name";
        String inventory = ip ? "asset_inventory" : "application_inventory";
        String reports = java.util.Arrays.stream(ReportType.values())
                .map(t -> "select " + column + " from " + t.name() + "_finding where lifecycle_state <> 'WITHDRAWN'")
                .collect(Collectors.joining(" union all "));
        String sql = "select exists(select 1 from (select i." + column + " from " + inventory
                + " i join cmdb_import_batch b on b.id=i.version_id where b.stage='ACTIVE' and b.status='READY'"
                + " union all " + reports + ") candidates where lower(" + column + ")=lower(?))";
        return Boolean.TRUE.equals(jdbc.queryForObject(sql, Boolean.class, value));
    }

    private AuthUserDto mapUserToDto(AppUser user) {
        List<UserScope> scopes = userScopeRepository.findByUserId(user.getId());
        List<UserScopeDto> scopeDtos = scopes.stream()
                .map(s -> new UserScopeDto(s.getId(), s.getIpAddress(), s.getApplicationName()))
                .collect(Collectors.toList());

        return new AuthUserDto(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getRole(),
                user.getStatus(),
                scopeDtos
        );
    }
}

