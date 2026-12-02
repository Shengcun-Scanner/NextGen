package com.wedbackendservice.nextgen.module.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wedbackendservice.nextgen.core.exception.AppException;
import com.wedbackendservice.nextgen.core.exception.ErrorCode;
import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.module.notification.dto.client.response.FaqResponse;
import com.wedbackendservice.nextgen.module.notification.dto.portal.request.FaqRequest;
import com.wedbackendservice.nextgen.module.notification.entity.FAQ;
import com.wedbackendservice.nextgen.module.notification.mapper.FaqMapper;
import com.wedbackendservice.nextgen.module.notification.repository.FAQRepository;
import com.wedbackendservice.nextgen.module.user.entity.User;
import com.wedbackendservice.nextgen.module.user.enums.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class FaqsServiceTest {

  @Mock private FAQRepository faqRepository;
  @Mock private SecurityHelper securityHelper;
  @Spy private FaqMapper faqMapper = Mappers.getMapper(FaqMapper.class);

  @InjectMocks private FaqsService faqsService;

  @Test
  void createFaq_allowsStaffUsingStaffOrAdminAuth() {
    User staff = User.builder().userId(20L).role(Role.STAFF).build();
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(staff);
    when(faqRepository.existsByQuestionIgnoreCase("Bảo hành bao lâu?")).thenReturn(false);
    when(faqRepository.save(any(FAQ.class)))
        .thenAnswer(
            inv -> {
              FAQ saved = inv.getArgument(0);
              saved.setFaqId(1L);
              return saved;
            });

    FaqResponse response =
        faqsService.createFaq(
            FaqRequest.builder()
                .question("  Bảo hành bao lâu? ")
                .answer("  12 tháng chính hãng. ")
                .category("WARRANTY")
                .displayOrder(1)
                .isActive(true)
                .build());

    assertThat(response.getFaqId()).isEqualTo(1L);
    assertThat(response.getQuestion()).isEqualTo("Bảo hành bao lâu?");
    assertThat(response.getAnswer()).isEqualTo("12 tháng chính hãng.");
    verify(securityHelper).authenticateStaffOrAdmin();
    verify(securityHelper, never()).authenticateAdmin();
  }

  @Test
  void createFaq_rejectsDuplicateQuestion() {
    when(securityHelper.authenticateStaffOrAdmin())
        .thenReturn(User.builder().userId(1L).role(Role.ADMIN).build());
    when(faqRepository.existsByQuestionIgnoreCase("Câu hỏi trùng")).thenReturn(true);

    FaqRequest req = FaqRequest.builder().question("Câu hỏi trùng").answer("Trả lời").build();

    assertThatThrownBy(() -> faqsService.createFaq(req))
        .isInstanceOf(AppException.class)
        .hasFieldOrPropertyWithValue("errorCode", ErrorCode.INVALID_REQUEST);
    verify(faqRepository, never()).save(any());
  }
}
