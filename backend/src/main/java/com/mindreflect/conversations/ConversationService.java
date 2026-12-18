package com.mindreflect.conversations;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import com.mindreflect.users.User;
import com.mindreflect.users.UserRepository;
import com.mindreflect.web.ApiRequestException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ConversationService {

    public static final String DEFAULT_TITLE = "New conversation";
    private static final Pattern INVALID_TITLE = Pattern.compile("[\\p{Cc}\\p{Cs}]");
    private static final Sort LIST_ORDER = Sort.by(Sort.Order.desc("updatedAt"), Sort.Order.desc("id"));

    private final ConversationRepository conversations;
    private final UserRepository users;

    ConversationService(ConversationRepository conversations, UserRepository users) {
        this.conversations = conversations;
        this.users = users;
    }

    @Transactional
    public ConversationView create(UUID userId, String input) {
        lockAccount(userId);
        String title = input == null ? DEFAULT_TITLE : validateTitle(input);
        return conversations.saveAndFlush(new Conversation(userId, title)).view();
    }

    public ConversationPage list(UUID userId, int page, int size, ConversationStatus status) {
        if (page < 0 || size < 1 || size > 50 || (long) page * size > Integer.MAX_VALUE) {
            throw new ApiRequestException(400, "INVALID_PAGINATION", "Choose a valid page and a size from 1 to 50.");
        }
        var request = PageRequest.of(page, size, LIST_ORDER);
        var result = status == null ? conversations.findByOwnerId(userId, request)
                : conversations.findByOwnerIdAndStatus(userId, status, request);
        return new ConversationPage(result.getContent().stream().map(Conversation::view).toList(),
                page, size, result.getTotalElements(), result.hasNext());
    }

    public ConversationView get(UUID userId, UUID id) {
        return owned(userId, id).view();
    }

    @Transactional
    public ConversationView update(UUID userId, UUID id, String title, ConversationStatus status) {
        lockAccount(userId);
        var current = get(userId, id);
        if (title == null && status == null) {
            throw new ApiRequestException(400, "EMPTY_UPDATE", "Provide a title or a conversation status.");
        }
        revise(userId, id, title == null ? current.title() : validateTitle(title),
                status == null ? current.status() : status);
        return get(userId, id);
    }

    @Transactional
    public void delete(UUID userId, UUID id) {
        lockAccount(userId);
        conversations.delete(owned(userId, id));
    }

    public void lockAccount(UUID userId) {
        users.lockById(userId).filter(User::isActive).orElseThrow(ApiRequestException::authenticationRequired);
    }

    public void revise(UUID userId, UUID id, String title, ConversationStatus status) {
        if (conversations.revise(id, userId, title, status) != 1) {
            throw notFound();
        }
    }

    private Conversation owned(UUID userId, UUID id) {
        return conversations.findByIdAndOwnerId(id, userId).orElseThrow(this::notFound);
    }

    private ApiRequestException notFound() {
        return new ApiRequestException(404, "CONVERSATION_NOT_FOUND", "Conversation not found.");
    }

    private String validateTitle(String input) {
        String title = input.strip();
        if (title.isBlank() || title.codePointCount(0, title.length()) > 200 || INVALID_TITLE.matcher(title).find()) {
            throw new ApiRequestException(Map.of("title", "Enter a title between 1 and 200 characters."));
        }
        return title;
    }

    public record ConversationPage(List<ConversationView> items, int page, int size, long totalElements, boolean hasNext) {
    }
}
