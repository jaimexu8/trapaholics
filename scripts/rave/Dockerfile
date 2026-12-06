# Audio tooling for the rave venue (scripts/rave/rave.py). Base image, ffmpeg and
# every Python package (requirements.txt, from `pip freeze`) are pinned.
FROM python:3.13.9-slim-trixie
RUN apt-get update \
 && apt-get install -y --no-install-recommends ffmpeg=7:7.1.6-0+deb13u1 \
 && rm -rf /var/lib/apt/lists/*
COPY requirements.txt /opt/requirements.txt
RUN pip install --no-cache-dir --disable-pip-version-check --root-user-action=ignore -r /opt/requirements.txt
ENV NUMBA_CACHE_DIR=/tmp/numba
