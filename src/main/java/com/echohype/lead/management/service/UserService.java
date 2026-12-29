package com.echohype.lead.management.service;

import com.echohype.lead.management.dto.UserDto;
import com.echohype.lead.management.entity.AuthProvider;
import com.echohype.lead.management.entity.User;
import com.echohype.lead.management.exception.EmailNotVerifiedException;
import com.echohype.lead.management.repository.UserRepository;
import com.echohype.lead.management.utils.JwtUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class UserService {

    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-z0-9._-]{3,}$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

    private final JwtUtil jwtUtil;
    private final UserRepository userRepository;
    private final BCryptPasswordEncoder passwordEncoder;
    private final EmailOtpService emailOtpService;
    private final GoogleTokenVerifierService googleTokenVerifierService;
    private final SecureRandom secureRandom = new SecureRandom();

    public Map<String, Object> userLogin(UserDto userDto) {
        String rawIdentifier = (userDto.getIdentifier() != null && !userDto.getIdentifier().isBlank())
                ? userDto.getIdentifier()
                : userDto.getUsername();

        if (rawIdentifier == null || rawIdentifier.isBlank() || userDto.getPassword() == null) {
            throw new BadCredentialsException("Invalid username or password");
        }

        String identifier = normalize(rawIdentifier);
        User user = userRepository.findByUsernameOrEmail(identifier, identifier);
        if (user == null) {
            throw new BadCredentialsException("Invalid username or password");
        }
        if (user.getPassword() == null) {
            throw new BadCredentialsException("This account uses Google Sign-In. Please sign in with Google.");
        }
        if (user.getEmail() != null && !Boolean.TRUE.equals(user.getEmailVerified())) {
            throw new EmailNotVerifiedException(user.getEmail());
        }
        if (!passwordEncoder.matches(userDto.getPassword(), user.getPassword())) {
            throw new BadCredentialsException("Invalid username or password");
        }

        return buildAuthResponse(user);
    }

    public Map<String, Object> userSignUp(UserDto userDto) {
        String username = normalize(userDto.getUsername());
        String email = normalize(userDto.getEmail());
        String password = userDto.getPassword() == null ? "" : userDto.getPassword();

        if (!USERNAME_PATTERN.matcher(username).matches()) {
            throw new IllegalArgumentException("Username must be at least 3 characters and contain only lowercase letters, numbers, '.', '_', or '-'");
        }
        if (!EMAIL_PATTERN.matcher(email).matches()) {
            throw new IllegalArgumentException("Please provide a valid email address");
        }
        if (password.length() < 8) {
            throw new IllegalArgumentException("Password must be at least 8 characters");
        }

        User existingByUsername = userRepository.findByUsername(username);
        User existingByEmail = userRepository.findByEmail(email);

        if (existingByUsername != null) {
            boolean isSameUnverifiedUser = existingByEmail != null
                    && existingByUsername.getId() != null
                    && existingByUsername.getId().equals(existingByEmail.getId())
                    && !Boolean.TRUE.equals(existingByUsername.getEmailVerified());
            if (!isSameUnverifiedUser) {
                throw new IllegalStateException("Username is already taken");
            }
        }

        User userToSave;
        if (existingByEmail != null) {
            if (Boolean.TRUE.equals(existingByEmail.getEmailVerified()) || !username.equals(existingByEmail.getUsername())) {
                throw new IllegalStateException("Email is already registered");
            }
            userToSave = existingByEmail;
            userToSave.setPassword(passwordEncoder.encode(password));
        } else {
            userToSave = new User();
            userToSave.setUsername(username);
            userToSave.setEmail(email);
            userToSave.setPassword(passwordEncoder.encode(password));
            userToSave.setEmailVerified(false);
            userToSave.setAuthProvider(AuthProvider.LOCAL);
        }

        userRepository.save(userToSave);
        emailOtpService.issueOtp(email);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("message", "Verification OTP sent to email");
        response.put("email", email);
        response.put("requiresVerification", true);
        return response;
    }

    public Map<String, Object> verifyOtp(String rawEmail, String rawOtp) {
        String email = normalize(rawEmail);
        if (!EMAIL_PATTERN.matcher(email).matches()) {
            throw new IllegalArgumentException("Please provide a valid email address");
        }

        emailOtpService.verifyOtp(email, rawOtp);

        User user = userRepository.findByEmail(email);
        if (user == null) {
            throw new BadCredentialsException("No account found for this email");
        }

        user.setEmailVerified(true);
        userRepository.save(user);

        return buildAuthResponse(user);
    }

    public Map<String, Object> resendOtp(String rawEmail) {
        String email = normalize(rawEmail);
        if (!EMAIL_PATTERN.matcher(email).matches()) {
            throw new IllegalArgumentException("Please provide a valid email address");
        }

        User user = userRepository.findByEmail(email);
        if (user == null) {
            throw new IllegalArgumentException("No account found for this email");
        }
        if (Boolean.TRUE.equals(user.getEmailVerified())) {
            throw new IllegalStateException("Email is already verified");
        }

        emailOtpService.resendOtp(email);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("message", "Verification OTP sent to email");
        response.put("email", email);
        return response;
    }

    public Map<String, Object> googleSignIn(String idToken) {
        GoogleTokenVerifierService.VerifiedGoogleUser googleUser = googleTokenVerifierService.verify(idToken);
        String email = normalize(googleUser.email());
        String sub = googleUser.sub();

        User user = userRepository.findByGoogleSub(sub);
        if (user == null) {
            user = userRepository.findByEmail(email);
            if (user != null) {
                user.setGoogleSub(sub);
                user.setEmailVerified(true);
                userRepository.save(user);
            } else {
                user = new User();
                user.setEmail(email);
                user.setGoogleSub(sub);
                user.setEmailVerified(true);
                user.setAuthProvider(AuthProvider.GOOGLE);
                user.setPassword(null);
                user.setUsername(generateUniqueUsername(email));
                userRepository.save(user);
            }
        }

        return buildAuthResponse(user);
    }

    private String generateUniqueUsername(String email) {
        String prefix = email.split("@", 2)[0]
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9._-]", "");
        if (prefix.length() < 3) {
            prefix = "user" + prefix;
        }
        String candidate = prefix;
        while (userRepository.findByUsername(candidate) != null) {
            candidate = prefix + (1000 + secureRandom.nextInt(9000));
        }
        return candidate;
    }

    private Map<String, Object> buildAuthResponse(User user) {
        String jwt = jwtUtil.generateToken(user.getUsername());
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("token", jwt);
        response.put("username", user.getUsername());
        if (user.getEmail() != null) {
            response.put("email", user.getEmail());
        }
        return response;
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
}
