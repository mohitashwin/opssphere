package com.opssphere.user;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    Page<User> findByEmailContainingIgnoreCase(String email, Pageable pageable);

    @Query("select count(u) from User u join u.roles r where r.name = 'ADMIN' and u.enabled = true")
    long countEnabledAdmins();

    @Query("""
            select distinct u from User u
            where u.enabled = true and u.email like concat('%', :domain)
            """)
    List<User> findEnabledByEmailDomain(@Param("domain") String domain);
}
