const ru = {
  network: {
    offline: "Нет подключения к интернету.",
  },
  generic: {
    yes: "Да",
    no: "Нет",
    cancel: "Отмена",
    no_results: "Ой! Кажется, ничего не найдено.",
  },
  pages: {
    home: "Главная",
    search: "Поиск",
    favorites: "Избранное",
    playlists: "Плейлисты",
  },
  search: {
    start: "Что бы вы хотели послушать?",
    error: "Ошибка при выполнении поиска в облаке.",
    no_results: "Результаты не найдены.",
    all: "Все",
    music: "Музыка",
  },
  favorites: {
    start: "У вас еще нет избранного? :O",
    delete: {
      header: "Удалить из избранного",
      message: "Вы уверены, что хотите удалить {title} из избранного?",
    },
    download: {
      header: "Скачать избранное",
      message:
        "Вы уверены, что хотите скачать все элементы из избранного? Убедитесь, что на вашем устройстве достаточно свободного места!",
    },
  },
  playlists: {
    start: "Создайте плейлист, чтобы начать, или...",
    delete: {
      header: "Удалить плейлист",
      message: "Вы уверены, что хотите удалить {title} из плейлистов?",
    },
  },
  playlist: {
    alreadyDownloaded: "Выбор уже был загружен.",
  },
  settings: {
    language: "Язык",
    theme: "Тема",
    cache: "Очистить кэш",
    cache_cleared: "Аудио из кэша удалено.",
    erase_all: "Удалить всё",
    erase: {
      header: "Удалить все данные",
      message:
        "Вы уверены, что хотите удалить всё и вернуться к начальному состоянию? Это нельзя отменить.",
    },
  },
  errors: {
    audio_unplayable: "Это аудио не может быть воспроизведено.",
    src_error: "Ошибка воспроизведения аудио.",
  },
  spotify: {
    link: "Подключить Spotify",
    unlink: "Отключить Spotify",
    import: "Импорт из Spotify",
    unlinked: "Аккаунт Spotify отсоединён.",
    not_linked: "Нет привязанного аккаунта Spotify.",
    link_process_failed: "Не удалось связать аккаунт Spotify.",
    starting_import: "Запуск импорта...",
    import_error: "Ошибка при импорте из Spotify.",
    favorites: {
      importing: "Импорт избранного... ({0} из {1})",
    },
  },
  update: {
    title: "Доступно обновление!",
    message: "Доступна версия {0}. Хотите ее скачать?",
  },
};

export default ru;
