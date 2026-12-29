package com.ticketflow.eventservice.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface CategoryRepository extends JpaRepository<Category, Long> {

    boolean existsByName(String name);

    boolean existsByNameAndIdNot(String name, Long id);

    @Transactional
    @Modifying
    @Query("""
            update Category category
            set category.name = :name, category.description = :description
            where category.id = :id
            """)
    int updateById(
            @Param("id") Long id,
            @Param("name") String name,
            @Param("description") String description
    );
}