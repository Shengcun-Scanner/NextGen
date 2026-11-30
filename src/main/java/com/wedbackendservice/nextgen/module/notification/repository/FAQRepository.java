package com.wedbackendservice.nextgen.module.notification.repository;

import com.wedbackendservice.nextgen.module.notification.entity.FAQ;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface FAQRepository extends JpaRepository<FAQ, Long>, JpaSpecificationExecutor<FAQ> {

  @Query(
      "SELECT f FROM FAQ f WHERE (f.isActive IS NULL OR f.isActive = true) "
          + "ORDER BY f.displayOrder ASC, f.faqId ASC")
  List<FAQ> findByIsActiveTrueOrderByDisplayOrderAsc();

  @Query(
      "SELECT f FROM FAQ f WHERE LOWER(f.category) = LOWER(:category) "
          + "AND (f.isActive IS NULL OR f.isActive = true) "
          + "ORDER BY f.displayOrder ASC, f.faqId ASC")
  List<FAQ> findByCategoryIgnoreCaseAndIsActiveTrueOrderByDisplayOrderAsc(
      @Param("category") String category);

  boolean existsByQuestionIgnoreCase(String question);
}
