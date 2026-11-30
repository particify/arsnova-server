FROM rabbitmq:4.4-alpine@sha256:a6b49ed79df2bc842eb3df93bdf5250d1abed236350b3e4560932e805253946c

RUN rabbitmq-plugins enable --offline rabbitmq_stomp

COPY logging.conf /etc/rabbitmq/conf.d/90-logging.conf
COPY advanced.config /etc/rabbitmq/
