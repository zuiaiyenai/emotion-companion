package com.emotioncompanion;

import static com.emotioncompanion.Domain.*;

import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface ChatMapper {
    CompanionProfile companion(@Param("user") String user);
    String activeStyle(@Param("user") String user);
    int saveCompanion(@Param("user") String user, @Param("profile") CompanionProfile profile);
    List<Conversation> conversations(@Param("user") String user);
    Conversation conversation(@Param("id") String id, @Param("user") String user);
    Conversation lockConversation(@Param("id") String id, @Param("user") String user);
    int insertConversation(@Param("id") String id, @Param("user") String user, @Param("title") String title);
    int renameConversation(@Param("id") String id, @Param("user") String user, @Param("title") String title);
    String userText(@Param("turn") String turn);
    String lockOwner(@Param("user") String user);
    int memoryCount(@Param("user") String user);
    int deleteConversation(@Param("id") String id, @Param("user") String user);
    int touchConversation(@Param("id") String id);

    List<Message> messages(@Param("id") String id, @Param("user") String user,
                           @Param("limit") int limit, @Param("offset") int offset);
    List<ContextMessage> context(@Param("id") String id, @Param("user") String user);
    Turn turn(@Param("conversation") String conversation, @Param("turn") String turn, @Param("user") String user);
    Turn byClientId(@Param("id") String id, @Param("client") String client);
    Turn generating(@Param("id") String id);
    int insertTurn(@Param("turn") String turn, @Param("id") String id, @Param("client") String client);
    int completeTurn(@Param("turn") String turn);
    int failTurn(@Param("turn") String turn);
    int expireTurns();
    int insertMessage(@Param("id") String id, @Param("turn") String turn, @Param("role") String role,
                      @Param("text") String text, @Param("sources") String sources);

    List<Memory> memories(@Param("user") String user);
    List<MemoryCandidate> enabledMemories(@Param("user") String user);
    MemoryScope.StoredSettings memorySettings(@Param("user") String user);
    int saveMemorySettings(@Param("user") String user, @Param("enabled") boolean enabled,
                           @Param("paused") String paused);
    String sourceConversation(@Param("id") String id, @Param("user") String user);
    String suggestionSource(@Param("id") String id, @Param("user") String user,
                            @Param("conversation") String conversation);
    boolean ownsAgreement(@Param("id") String id, @Param("user") String user);
    MemoryScope.RecentTurn recentMemoryTurn(@Param("conversation") String conversation, @Param("user") String user);
    void hideMemorySource(@Param("turn") String turn, @Param("user") String user);
    void hideMemorySourceMessage(@Param("message") String message, @Param("user") String user);
    void recordUsedMemory(@Param("turn") String turn, @Param("id") String id, @Param("mentioned") boolean mentioned);
    Memory memory(@Param("id") String id, @Param("user") String user);
    int insertMemory(@Param("id") String id, @Param("user") String user, @Param("text") String text,
                     @Param("source") String source, @Param("category") String category,
                     @Param("agreement") String agreement);
    int updateMemory(@Param("id") String id, @Param("user") String user, @Param("text") String text,
                     @Param("enabled") boolean enabled, @Param("category") String category,
                     @Param("agreement") String agreement);
    int deleteMemory(@Param("id") String id, @Param("user") String user);
}
