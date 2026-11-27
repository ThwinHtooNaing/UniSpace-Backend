package com.unispace.identity.application;

import com.unispace.channel.persistence.ChannelStore;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.identity.application.AuthenticationStateService.Role;
import com.unispace.identity.persistence.ProfileRepository;
import java.math.BigInteger;
import java.util.List;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class CurrentProfileService {
    public enum Provider { GOOGLE, APPLE }
    public record ProviderStatus(Provider provider, boolean linked) {}
    public record LinkedProviders(List<ProviderStatus> providers) {
        boolean isLinked(Provider provider) {
            return providers.stream().anyMatch(status -> status.provider() == provider && status.linked());
        }
    }
    public record Membership(String channelId, String channelName, boolean owner) {}
    public record Profile(String userId, String firstName, String lastName, String studentId, String universityEmail,
                          Role role, Membership membership, List<ProviderStatus> providers) {}

    public static final class ProfileUnavailable extends RuntimeException {}

    private final AuthenticationStateService state;
    private final ProfileRepository profiles;
    private final ChannelStore channels;

    public CurrentProfileService(AuthenticationStateService state, ProfileRepository profiles, ChannelStore channels) {
        this.state = state;
        this.profiles = profiles;
        this.channels = channels;
    }

    public Profile get(AccessSession session) {
        var role = currentRole(session);
        var user = session.userId();
        var details = profiles.details(user).orElseThrow(ProfileUnavailable::new);
        if (missing(details.firstName()) || missing(details.lastName()) || missing(details.studentId())
                || missing(details.universityEmail())) throw new ProfileUnavailable();
        var current = channels.currentMembership(user).map(channel ->
                new Membership(channel.channelId().toString(), channel.channelName(), channel.owner())).orElse(null);
        var providers = linkedProviders(user);
        if (providers.providers().stream().noneMatch(ProviderStatus::linked)) throw new ProfileUnavailable();
        return new Profile(user.toString(), details.firstName(), details.lastName(), details.studentId(),
                details.universityEmail(), role, current, providers.providers());
    }

    public LinkedProviders linkedProviders(AccessSession session) {
        currentRole(session);
        return linkedProviders(session.userId());
    }

    LinkedProviders linkedProviders(BigInteger userId) {
        var linked = profiles.linkedProviders(userId);
        return new LinkedProviders(List.of(new ProviderStatus(Provider.GOOGLE, linked.contains("GOOGLE")),
                new ProviderStatus(Provider.APPLE, linked.contains("APPLE"))));
    }

    private Role currentRole(AccessSession session) {
        if (session == null) throw new AccessDeniedException("A current access session is required");
        return state.lockAccessRole(session.userId(), session.sessionId())
                .orElseThrow(() -> new AccessDeniedException("A current access session is required"));
    }

    private static boolean missing(String value) {
        return value == null || value.isBlank();
    }
}
