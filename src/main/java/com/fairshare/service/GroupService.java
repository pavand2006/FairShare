package com.fairshare.service;

import com.fairshare.dto.CreateGroupRequest;
import com.fairshare.dto.GroupDetailView;
import com.fairshare.dto.GroupMemberView;
import com.fairshare.dto.GroupSummaryView;
import com.fairshare.model.ExpenseGroup;
import com.fairshare.model.GroupMember;
import com.fairshare.model.GroupRole;
import com.fairshare.model.User;
import com.fairshare.repository.ExpenseGroupRepository;
import com.fairshare.repository.GroupMemberRepository;
import com.fairshare.repository.UserRepository;
import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GroupService {

    private static final String INVITE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int INVITE_CODE_LENGTH = 8;

    private final ExpenseGroupRepository expenseGroupRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final UserRepository userRepository;
    private final SecureRandom secureRandom = new SecureRandom();

    public GroupService(
            ExpenseGroupRepository expenseGroupRepository,
            GroupMemberRepository groupMemberRepository,
            UserRepository userRepository) {
        this.expenseGroupRepository = expenseGroupRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.userRepository = userRepository;
    }

    @Transactional
    public ExpenseGroup createGroup(Long userId, CreateGroupRequest request) {
        String inviteCode = generateUniqueInviteCode();
        String description = (request.getDescription() == null || request.getDescription().isBlank())
                ? null
                : request.getDescription().trim();

        ExpenseGroup group = new ExpenseGroup(
                request.getName().trim(),
                description,
                request.getCategory(),
                inviteCode,
                userId
        );
        ExpenseGroup savedGroup = expenseGroupRepository.save(group);

        GroupMember ownerMembership = new GroupMember(savedGroup.getId(), userId, GroupRole.OWNER);
        groupMemberRepository.save(ownerMembership);

        return savedGroup;
    }

    @Transactional
    public ExpenseGroup joinGroup(Long userId, String rawInviteCode) {
        String normalizedCode = rawInviteCode == null ? "" : rawInviteCode.trim().toUpperCase(Locale.ROOT);
        ExpenseGroup group = expenseGroupRepository.findByInviteCode(normalizedCode)
                .orElseThrow(() -> new InvalidInviteCodeException("Invalid invitation code. Please check and try again."));

        if (groupMemberRepository.existsByGroupIdAndUserId(group.getId(), userId)) {
            throw new AlreadyGroupMemberException("You are already a member of this group.");
        }

        groupMemberRepository.save(new GroupMember(group.getId(), userId, GroupRole.MEMBER));
        return group;
    }

    @Transactional(readOnly = true)
    public List<GroupSummaryView> getUserGroups(Long userId) {
        List<ExpenseGroup> groups = expenseGroupRepository.findAllByMemberUserIdOrderByCreatedAtDesc(userId);
        if (groups.isEmpty()) {
            return List.of();
        }

        Map<Long, GroupRole> roleByGroupId = groupMemberRepository.findByUserId(userId).stream()
                .collect(Collectors.toMap(GroupMember::getGroupId, GroupMember::getRole));

        return groups.stream()
                .map(group -> new GroupSummaryView(
                        group.getId(),
                        group.getName(),
                        group.getDescription(),
                        group.getCategory(),
                        group.getInviteCode(),
                        roleByGroupId.getOrDefault(group.getId(), GroupRole.MEMBER),
                        groupMemberRepository.countByGroupId(group.getId()),
                        group.getCreatedAt()
                ))
                .toList();
    }

    @Transactional(readOnly = true)
    public GroupDetailView getGroupDetailForMember(Long groupId, Long userId) {
        ExpenseGroup group = expenseGroupRepository.findById(groupId)
                .orElseThrow(() -> new GroupNotFoundException("Group not found."));

        GroupMember currentMember = groupMemberRepository.findByGroupIdAndUserId(groupId, userId)
                .orElseThrow(() -> new GroupAccessDeniedException("You are not a member of this group."));

        List<GroupMember> memberships = groupMemberRepository.findByGroupIdOrderByJoinedAtAsc(groupId);
        List<Long> userIds = memberships.stream().map(GroupMember::getUserId).toList();
        Map<Long, User> usersById = userRepository.findAllById(userIds).stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));

        List<GroupMemberView> memberViews = memberships.stream()
                .map(member -> {
                    User user = usersById.get(member.getUserId());
                    String name = user != null ? user.getName() : "Member";
                    String email = user != null ? user.getEmail() : "";
                    return new GroupMemberView(
                            member.getUserId(),
                            name,
                            email,
                            member.getRole(),
                            member.getJoinedAt()
                    );
                })
                .toList();

        return new GroupDetailView(group, currentMember.getRole(), memberViews);
    }

    private String generateUniqueInviteCode() {
        for (int attempt = 0; attempt < 10; attempt++) {
            String candidate = randomCode();
            if (!expenseGroupRepository.existsByInviteCode(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Unable to generate a unique invitation code.");
    }

    private String randomCode() {
        StringBuilder sb = new StringBuilder(INVITE_CODE_LENGTH);
        for (int i = 0; i < INVITE_CODE_LENGTH; i++) {
            sb.append(INVITE_ALPHABET.charAt(secureRandom.nextInt(INVITE_ALPHABET.length())));
        }
        return sb.toString();
    }
}
