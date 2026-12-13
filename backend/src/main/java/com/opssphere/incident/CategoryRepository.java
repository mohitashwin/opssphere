package com.opssphere.incident;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CategoryRepository extends JpaRepository<Category, Long> {

    Optional<Category> findByNameAndActiveTrue(String name);

    List<Category> findByActiveTrueOrderByName();

    boolean existsByIdAndActiveTrue(Long id);
}
