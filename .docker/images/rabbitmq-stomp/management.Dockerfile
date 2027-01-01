FROM rabbitmq:4.4-management-alpine@sha256:83234e1db7e689cc6cdc0bc1f2d05ca73262f172d5755964d02231332a996794

RUN rabbitmq-plugins enable --offline rabbitmq_stomp

COPY logging.conf /etc/rabbitmq/conf.d/90-logging.conf
COPY advanced.config /etc/rabbitmq/
