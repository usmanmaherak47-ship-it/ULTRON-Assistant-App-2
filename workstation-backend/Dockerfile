FROM mcr.microsoft.com/playwright:v1.49.1-jammy

WORKDIR /srv/workstation
RUN useradd -m -u 1001 aira && chown -R aira:aira /srv/workstation

COPY package.json ./
RUN npm install --omit=dev
COPY server.js ./

USER aira
ENV NODE_ENV=production
ENV PORT=8080
EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --retries=3 CMD node -e "const p=process.env.PORT||8080;fetch('http://127.0.0.1:'+p+'/health').then(r=>process.exit(r.ok?0:1)).catch(()=>process.exit(1))"
CMD ["node", "server.js"]
