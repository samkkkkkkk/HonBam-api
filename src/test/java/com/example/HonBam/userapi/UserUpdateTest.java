package com.example.HonBam.userapi;

import com.example.HonBam.auth.TokenProvider;
import com.example.HonBam.auth.service.ExternalProfileImageService;
import com.example.HonBam.chatapi.dto.response.ChatMessageResponseDTO;
import com.example.HonBam.chatapi.entity.ChatMessage;
import com.example.HonBam.chatapi.entity.ChatRoom;
import com.example.HonBam.chatapi.entity.MessageType;
import com.example.HonBam.chatapi.repository.ChatMessageRepository;
import com.example.HonBam.chatapi.service.ChatMessageService;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.exception.BadRequestException;
import com.example.HonBam.upload.dto.UploadCompleteRequest;
import com.example.HonBam.upload.entity.MediaPurpose;
import com.example.HonBam.upload.service.UploadService;
import com.example.HonBam.userapi.dto.request.UserUpdateRequestDTO;
import com.example.HonBam.userapi.dto.request.UserUpdateRequestDTO.UserUpdateRequestDTOBuilder;
import com.example.HonBam.userapi.dto.response.UserInfoResponseDTO;
import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.repository.UserRepository;
import com.example.HonBam.userapi.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

import javax.servlet.Filter;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

/** 회원 정보 수정과, 바꾼 닉네임·사진이 채팅과 소셜 로그인에서도 유지되는지 확인한다. */
class UserUpdateTest extends TestContainerConfig {

    private static final String KAKAO_URL = "https://k.kakaocdn.net/dn/" + UUID.randomUUID() + "/img.jpg";

    @MockBean
    S3Client s3Client;
    @Autowired
    WebApplicationContext context;
    @Autowired
    @Qualifier("springSecurityFilterChain")
    Filter securityFilter;
    @Autowired
    TokenProvider tokenProvider;
    @Autowired
    ChatTestFixture fixture;
    @Autowired
    UserService userService;
    @Autowired
    UserRepository userRepository;
    @Autowired
    UploadService uploadService;
    @Autowired
    ExternalProfileImageService externalProfileImageService;
    @Autowired
    ChatMessageService chatMessageService;
    @Autowired
    ChatMessageRepository chatMessageRepository;

    private final String nickname = "n" + UUID.randomUUID().toString().substring(0, 8);
    private final String imageKey = "profile/" + UUID.randomUUID() + ".png";
    private final String missingKey = "profile/" + UUID.randomUUID() + ".png";

    private User user;
    private User other;

    @BeforeEach
    void setUp() {
        List<User> users = fixture.createUsers(2);
        user = users.get(0);
        other = users.get(1);

        when(s3Client.headObject(any(HeadObjectRequest.class))).thenAnswer(invocation -> {
            if (invocation.<HeadObjectRequest>getArgument(0).key().equals(missingKey)) {
                throw NoSuchKeyException.builder().message("없는 파일").build();
            }
            return HeadObjectResponse.builder().contentType("image/png").contentLength(1024L).build();
        });
    }

    @Test
    @DisplayName("보낸 항목만 바꾸고 나머지는 그대로 둔다")
    void changesOnlySentFields() {
        update(request().phoneNumber("01012345678"));
        UserInfoResponseDTO updated = update(request().nickname(nickname));

        assertThat(updated.getNickname()).isEqualTo(nickname);
        assertThat(updated.getPhoneNumber()).isEqualTo("01012345678");
        User saved = reload();
        assertThat(saved.getNickname()).isEqualTo(nickname);
        assertThat(saved.getPhoneNumber()).isEqualTo("01012345678");
        assertThat(saved.getEmail()).isEqualTo(user.getEmail());
        assertThat(saved.getUserName()).isEqualTo(user.getUserName());
        assertThat(saved.getPassword()).isEqualTo(user.getPassword());
    }

    @Test
    @DisplayName("다른 회원의 닉네임은 쓸 수 없고, 자기 닉네임의 대소문자는 바꿀 수 있다")
    void rejectsNicknameOfAnotherUser() {
        userService.update(other.getId(), request().nickname(nickname).build());

        assertThatThrownBy(() -> update(request().nickname(nickname).phoneNumber("01012345678")))
                .isInstanceOf(BadRequestException.class).hasMessage("중복된 닉네임입니다.");
        assertThat(reload().getNickname()).isEqualTo(user.getNickname());
        assertThat(reload().getPhoneNumber()).isNull();

        String upper = nickname.toUpperCase();
        assertThat(userService.update(other.getId(), request().nickname(upper).build()).getNickname()).isEqualTo(upper);
    }

    @Test
    @DisplayName("프로필 사진을 올리고, 다른 사진으로 바꾸고, 지울 수 있다")
    void changesAndRemovesProfileImage() {
        update(request().profileImageKey(imageKey));
        assertThat(profileUrl()).contains(imageKey);

        String nextKey = "profile/" + UUID.randomUUID() + ".png";
        update(request().profileImageKey(nextKey));
        assertThat(profileUrl()).contains(nextKey);

        update(request().nickname(nickname));
        assertThat(profileUrl()).contains(nextKey);

        update(request().removeProfileImage(true));
        assertThat(profileUrl()).isNull();
    }

    @Test
    @DisplayName("없는 파일이나 다른 사람의 파일이면 함께 보낸 닉네임도 바꾸지 않는다")
    void changesNothingWhenImageIsInvalid() {
        uploadService.completeUpload(other.getId(), List.of(new UploadCompleteRequest(imageKey, MediaPurpose.PROFILE)));

        for (String key : List.of(missingKey, imageKey)) {
            assertThatThrownBy(() -> update(request().nickname(nickname).profileImageKey(key)))
                    .isInstanceOf(BadRequestException.class);
        }

        assertThat(reload().getNickname()).isEqualTo(user.getNickname());
        assertThat(profileUrl()).isNull();
    }

    @Test
    @DisplayName("직접 바꾸거나 지운 사진은 소셜 로그인 때 제공자의 사진으로 덮어쓰지 않는다")
    void keepsCustomImageOnSocialLogin() {
        socialLogin();
        assertThat(profileUrl()).isEqualTo(KAKAO_URL);

        update(request().nickname(nickname));
        externalProfileImageService.sync(reload(), KAKAO_URL + "?new");
        assertThat(profileUrl()).isEqualTo(KAKAO_URL + "?new"); // 사진을 바꾸지 않았으면 계속 맞춘다

        update(request().profileImageKey(imageKey));
        socialLogin();
        assertThat(profileUrl()).contains(imageKey);

        update(request().removeProfileImage(true));
        socialLogin();
        assertThat(profileUrl()).isNull();
    }

    @Test
    @DisplayName("예전 채팅 메시지에도 바꾼 닉네임이 보이고, 탈퇴한 회원은 저장된 이름이 남는다")
    void showsCurrentNicknameInChat() {
        ChatRoom room = fixture.createRoom(List.of(user, other));
        for (User sender : List.of(user, other)) {
            chatMessageRepository.save(ChatMessage.builder().room(room).senderId(sender.getId())
                    .senderName(sender.getNickname()).messageType(MessageType.TEXT).content("안녕").build());
        }

        update(request().nickname(nickname));
        userService.delete(other.getId());

        assertThat(senderNames(chatMessageService.getMessagesByRoom(room.getRoomUuid(), user.getId())))
                .containsExactlyInAnyOrder(nickname, other.getNickname());
        assertThat(senderNames(chatMessageService.getMessagesCursor(room.getRoomUuid(), user.getId(), null, 30)))
                .containsExactlyInAnyOrder(nickname, other.getNickname());
    }

    @Test
    @DisplayName("로그인한 회원만, 가입할 때와 같은 규칙에 맞는 값으로 바꿀 수 있다")
    void validatesRequest() throws Exception {
        String valid = "{\"nickname\":\"" + nickname + "\"}";
        assertThat(send(valid, null).getStatus()).isEqualTo(401);

        for (String invalid : List.of("", "네글자임", "1숫자로시작", "열한글자가넘는닉네임임", "공백 있는이름", "<b>굵게")) {
            assertInvalid("{\"nickname\":\"" + invalid + "\"}", "nickname");
        }
        for (String invalid : List.of("", "0212345678", "010-1234-5678", "010123")) {
            assertInvalid("{\"phoneNumber\":\"" + invalid + "\"}", "phoneNumber");
        }
        assertThat(reload().getNickname()).isEqualTo(user.getNickname());

        MockHttpServletResponse response = send(valid, user);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8))
                .contains("\"nickname\":\"" + nickname + "\"").doesNotContain("password");
    }

    private static UserUpdateRequestDTOBuilder request() {
        return UserUpdateRequestDTO.builder();
    }

    private UserInfoResponseDTO update(UserUpdateRequestDTOBuilder request) {
        return userService.update(user.getId(), request.build());
    }

    private User reload() {
        return userRepository.findById(user.getId()).orElseThrow();
    }

    private String profileUrl() {
        return userService.getProfileUrl(user.getId());
    }

    /** 로그인할 때마다 회원을 새로 조회해 제공자의 사진과 맞추는 것을 재현한다. */
    private void socialLogin() {
        externalProfileImageService.sync(reload(), KAKAO_URL);
    }

    private static List<String> senderNames(List<ChatMessageResponseDTO> messages) {
        return messages.stream().map(ChatMessageResponseDTO::getSenderName).collect(Collectors.toList());
    }

    private void assertInvalid(String body, String field) throws Exception {
        MockHttpServletResponse response = send(body, user);
        assertThat(response.getStatus()).as(body).isEqualTo(400);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo("입력값을 확인해주세요: " + field);
    }

    private MockHttpServletResponse send(String body, User sender) throws Exception {
        MockHttpServletRequestBuilder request = patch("/api/users/userinfo")
                .contentType(MediaType.APPLICATION_JSON).content(body);
        if (sender != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenProvider.createAccessToken(sender));
        }
        return MockMvcBuilders.webAppContextSetup(context).addFilters(securityFilter).build()
                .perform(request).andReturn().getResponse();
    }
}
