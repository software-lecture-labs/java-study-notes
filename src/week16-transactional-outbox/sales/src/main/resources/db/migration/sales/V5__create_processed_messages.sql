CREATE TABLE processed_messages (
    message_id    UUID                      NOT NULL,
    receiver      VARCHAR(60)               NOT NULL,
    processed_at  TIMESTAMP WITH TIME ZONE  NOT NULL,
    CONSTRAINT pk_processed_messages PRIMARY KEY (message_id, receiver)
);
