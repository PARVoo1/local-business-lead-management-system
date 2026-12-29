package com.echohype.lead.management.repository;

import com.echohype.lead.management.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {

    User findByUsername(String username);
    User findByEmail(String email);
    User findByUsernameOrEmail(String username, String email);
    User findByGoogleSub(String googleSub);
    User findByWhatsappNumberId(String whatsappNumberId);
    User findByInstagramId(String instagramId);

}
