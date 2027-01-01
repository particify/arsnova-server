FROM rabbitmq:4.4-alpine@sha256:8080b109cf21c965a4bc0015e93b1b64c07f435b1586a959990f7de742934b43

RUN rabbitmq-plugins enable --offline rabbitmq_stomp

COPY logging.conf /etc/rabbitmq/conf.d/90-logging.conf
COPY advanced.config /etc/rabbitmq/
