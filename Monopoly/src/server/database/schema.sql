CREATE TABLE IF NOT EXISTS users (
    id INT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(50) NOT NULL UNIQUE,
    display_name VARCHAR(100) NULL,
    password_hash VARCHAR(128) NOT NULL,
    elo INT NOT NULL DEFAULT 1000,
    wins INT NOT NULL DEFAULT 0,
    losses INT NOT NULL DEFAULT 0,
    games_played INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_elo (elo DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS match_history (
    id INT AUTO_INCREMENT PRIMARY KEY,
    winner_id INT NOT NULL,
    loser_id INT NOT NULL,
    winner_elo_before INT NOT NULL,
    winner_elo_after INT NOT NULL,
    loser_elo_before INT NOT NULL,
    loser_elo_after INT NOT NULL,
    played_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (winner_id) REFERENCES users(id) ON DELETE CASCADE,
    FOREIGN KEY (loser_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS matches (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    room_id VARCHAR(64) NOT NULL,
    room_name VARCHAR(100) NOT NULL,
    host_user_id INT NULL,
    max_players TINYINT NOT NULL,
    bot_count TINYINT NOT NULL DEFAULT 0,
    endless_mode BOOLEAN NOT NULL DEFAULT FALSE,
    has_password BOOLEAN NOT NULL DEFAULT FALSE,
    win_conditions_json TEXT NULL,
    total_turns INT NOT NULL DEFAULT 0,
    total_rounds INT NOT NULL DEFAULT 0,
    winner_user_id INT NULL,
    winner_name VARCHAR(100) NULL,
    win_reason VARCHAR(64) NULL,
    win_reason_label VARCHAR(150) NULL,
    started_at TIMESTAMP NULL,
    finished_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_matches_finished_at (finished_at DESC),
    INDEX idx_matches_winner_user_id (winner_user_id),
    INDEX idx_matches_room_id (room_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS match_participants (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    match_id BIGINT NOT NULL,
    user_id INT NULL,
    player_name VARCHAR(100) NOT NULL,
    is_bot BOOLEAN NOT NULL DEFAULT FALSE,
    final_status VARCHAR(24) NOT NULL,
    final_money INT NOT NULL DEFAULT 0,
    final_net_worth INT NOT NULL DEFAULT 0,
    properties_count INT NOT NULL DEFAULT 0,
    placement TINYINT NOT NULL,
    elo_before INT NULL,
    elo_after INT NULL,
    FOREIGN KEY (match_id) REFERENCES matches(id) ON DELETE CASCADE,
    INDEX idx_participants_user_id (user_id),
    INDEX idx_participants_match_id (match_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
