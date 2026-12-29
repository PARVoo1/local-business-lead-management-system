package com.echohype.lead.management.service;

import com.echohype.lead.management.dto.UserDto;
import com.echohype.lead.management.entity.User;
import com.echohype.lead.management.repository.UserRepository;
import com.echohype.lead.management.utils.JwtUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.Locale;

@Service
@RequiredArgsConstructor
public class UserService {

    private final JwtUtil jwtUtil;
    private final UserRepository userRepository;
    private final BCryptPasswordEncoder passwordEncoder;

    public String userLogin(UserDto userDto) {
        if (userDto.getUsername() == null || userDto.getPassword() == null) {
            throw new BadCredentialsException("Invalid username or password");
        }

        String username = userDto.getUsername().trim().toLowerCase(Locale.ROOT);
        User user = userRepository.findByUsername(username);
        if (user == null || !passwordEncoder.matches(userDto.getPassword(), user.getPassword())) {
            throw new BadCredentialsException("Invalid username or password");
        }
        return jwtUtil.generateToken(username);
    }

    public String userSignUp(UserDto userDto) {
        String username = userDto.getUsername() == null ? "" : userDto.getUsername().trim().toLowerCase(Locale.ROOT);
        String password = userDto.getPassword() == null ? "" : userDto.getPassword();

        if (username.length() < 3) {
            throw new IllegalArgumentException("Username must be at least 3 characters");
        }
        if (password.length() < 8) {
            throw new IllegalArgumentException("Password must be at least 8 characters");
        }
        if (userRepository.findByUsername(username) != null) {
            throw new IllegalStateException("Username is already taken");
        }

        User user = new User();
        user.setUsername(username);
        user.setPassword(passwordEncoder.encode(password));
        userRepository.save(user);

        return jwtUtil.generateToken(username);
    }
}