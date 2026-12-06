# Audio tooling for the rave venue (scripts/rave/rave.py). Base image and
# ffmpeg are pinned by exact version.
FROM python:3.13.9-slim-trixie
RUN apt-get update \
 && apt-get install -y --no-install-recommends ffmpeg=7:7.1.6-0+deb13u1 \
 && rm -rf /var/lib/apt/lists/*
