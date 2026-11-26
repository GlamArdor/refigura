package com.glamardor.figurashare.storage;

import java.util.Map;

/**
 * Канал раздачи. Реализаций две: папка на диске для отладки
 * и приватный репозиторий Codeberg для игры.
 */
public interface Storage {

    /** Дешёвый маркер изменений: если не поменялся, в канал никто ничего не клал. */
    String revision() throws Exception;

    /** Имя файла -> хеш содержимого. */
    Map<String, String> list() throws Exception;

    /** Содержимое файла или null, если его нет. */
    byte[] get(String name) throws Exception;

    /**
     * Создать или перезаписать файл. previousHash = null, если файла ещё нет.
     * Текст note уходит в сообщение коммита: снаружи содержимое зашифровано,
     * и это единственный способ потом понять, кто и когда перезаписал чужой файл.
     */
    void put(String name, byte[] data, String previousHash, String note) throws Exception;

    /**
     * Убрать файл из канала. Нужно администрации: аватар, который сняли с игрока,
     * не должен всплыть у того, кто зайдёт следующим. Если файла уже нет — не ошибка.
     */
    void delete(String name, String previousHash, String note) throws Exception;

    /** Как называется файл этого игрока в хранилище. */
    String fileName(String nickname);

    String describe();
}
