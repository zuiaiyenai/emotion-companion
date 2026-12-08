package com.emotioncompanion;

import static com.emotioncompanion.Domain.*;

import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface ChatMapper {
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
    List<String> enabledMemories(@Param("user") String user);
    Memory memory(@Param("id") String id, @Param("user") String user);
    boolean ownsUserMessage(@Param("id") String id, @Param("user") String user);
    int insertMemory(@Param("id") String id, @Param("user") String user, @Param("text") String text,
                     @Param("source") String source);
    int updateMemory(@Param("id") String id, @Param("user") String user, @Param("text") String text,
                     @Param("enabled") boolean enabled);
    int deleteMemory(@Param("id") String id, @Param("user") String user);
}
