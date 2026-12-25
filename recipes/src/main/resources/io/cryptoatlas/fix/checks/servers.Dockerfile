FROM ubuntu:26.04
RUN apt-get update -q \
 && apt-get install -y -q --no-install-recommends nginx openssl openssh-server openssh-client \
 && rm -rf /var/lib/apt/lists/*
