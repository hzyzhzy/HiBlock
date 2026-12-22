import net from 'node:net';

export const RCON_PACKET_TYPE = Object.freeze({ RESPONSE: 0, COMMAND: 2, AUTH: 3 });
export const LOOPBACK_HOSTS = Object.freeze(['127.0.0.1', 'localhost', '::1']);

function isLoopback(host) {
  return LOOPBACK_HOSTS.includes(String(host).toLowerCase());
}

/** Source RCON packet: length(int32LE)=id+type+body+NUL+extraNUL. */
export function encodeRconPacket(id, type, body = '') {
  if (!Number.isInteger(id) || !Number.isInteger(type)) throw new TypeError('RCON id/type 必须是整数');
  const payload = Buffer.from(String(body), 'utf8');
  const length = 4 + 4 + payload.length + 2;
  const packet = Buffer.alloc(4 + length);
  packet.writeInt32LE(length, 0);
  packet.writeInt32LE(id, 4);
  packet.writeInt32LE(type, 8);
  payload.copy(packet, 12);
  return packet;
}

export function decodeRconPacket(buffer) {
  if (!Buffer.isBuffer(buffer) || buffer.length < 14) throw new RangeError('RCON 包过短');
  const length = buffer.readInt32LE(0);
  if (length < 10 || length > 1024 * 1024 || buffer.length < 4 + length) throw new RangeError(`RCON 包长度非法：${length}`);
  const id = buffer.readInt32LE(4);
  const type = buffer.readInt32LE(8);
  let body = buffer.subarray(12, 4 + length);
  while (body.length > 0 && body[body.length - 1] === 0) body = body.subarray(0, body.length - 1);
  return { id, type, body: body.toString('utf8'), consumed: 4 + length };
}

export function assertLoopback(host) {
  if (!isLoopback(host)) {
    throw new Error(`安全限制：验证夹具只允许连接回环地址（127.0.0.1/localhost/::1），拒绝 ${String(host)}；不会连接公网生产服`);
  }
}

export class RconClient {
  constructor({ host = '127.0.0.1', port, password, connectTimeoutMs = 5000, requestTimeoutMs = 8000, idleMs = 35 }) {
    assertLoopback(host);
    if (!Number.isInteger(port) || port < 1 || port > 65535) throw new RangeError('RCON 端口须为 1–65535 的整数');
    if (typeof password !== 'string') throw new TypeError('RCON password 必须是字符串');
    this.host = host;
    this.port = port;
    this.password = password;
    this.connectTimeoutMs = connectTimeoutMs;
    this.requestTimeoutMs = requestTimeoutMs;
    this.idleMs = idleMs;
    this.socket = null;
    this.buffer = Buffer.alloc(0);
    this.nextId = 2;
    this.pending = null;
    this.authenticated = false;
  }

  connect() {
    return new Promise((resolve, reject) => {
      let settled = false;
      const socket = net.createConnection({ host: this.host, port: this.port });
      this.socket = socket;
      const timer = setTimeout(() => {
        if (settled) return;
        settled = true;
        socket.destroy();
        reject(new Error(`连接 RCON ${this.host}:${this.port} 超时`));
      }, this.connectTimeoutMs);
      const fail = (error) => {
        if (settled) return;
        settled = true;
        clearTimeout(timer);
        if (this.socket === socket) this.socket = null;
        reject(error);
      };
      socket.once('error', fail);
      socket.once('connect', () => {
        const authPacket = encodeRconPacket(1, RCON_PACKET_TYPE.AUTH, this.password);
        const authTimer = setTimeout(() => fail(new Error('RCON 认证超时')), this.connectTimeoutMs);
        const onData = (chunk) => {
          this.buffer = Buffer.concat([this.buffer, chunk]);
          try {
            while (this.buffer.length >= 4) {
              const length = this.buffer.readInt32LE(0);
              if (length < 10 || length > 1024 * 1024) throw new RangeError(`RCON 响应长度非法：${length}`);
              if (this.buffer.length < 4 + length) return;
              const packet = decodeRconPacket(this.buffer.subarray(0, 4 + length));
              this.buffer = this.buffer.subarray(packet.consumed);
              if (packet.type === RCON_PACKET_TYPE.RESPONSE || packet.id === 1) {
                clearTimeout(authTimer);
                socket.removeListener('data', onData);
                if (packet.id === -1) {
                  socket.destroy();
                  fail(new Error('RCON 认证失败（密码不匹配）'));
                  return;
                }
                this.authenticated = true;
                socket.on('data', (data) => this._onData(data));
                socket.on('close', () => this._onClose());
                socket.on('error', (error) => this._onError(error));
                settled = true;
                clearTimeout(timer);
                this.buffer = this.buffer.length ? this.buffer : Buffer.alloc(0);
                resolve(this);
                return;
              }
            }
          } catch (error) {
            socket.destroy();
            clearTimeout(authTimer);
            fail(error);
          }
        };
        socket.on('data', onData);
        socket.write(authPacket);
      });
    });
  }

  _onData(chunk) {
    this.buffer = Buffer.concat([this.buffer, chunk]);
    try {
      while (this.buffer.length >= 4) {
        const length = this.buffer.readInt32LE(0);
        if (length < 10 || length > 1024 * 1024) throw new RangeError(`RCON 响应长度非法：${length}`);
        if (this.buffer.length < 4 + length) return;
        const packet = decodeRconPacket(this.buffer.subarray(0, 4 + length));
        this.buffer = this.buffer.subarray(packet.consumed);
        if (this.pending && (packet.id === this.pending.id || packet.type === RCON_PACKET_TYPE.RESPONSE)) {
          this._appendResponse(packet.body);
        }
      }
    } catch (error) {
      this._onError(error);
    }
  }

  _appendResponse(text) {
    const pending = this.pending;
    if (!pending) return;
    pending.parts.push(text);
    clearTimeout(pending.idleTimer);
    pending.idleTimer = setTimeout(() => this._finishPending(), this.idleMs);
  }

  _finishPending() {
    const pending = this.pending;
    if (!pending) return;
    this.pending = null;
    clearTimeout(pending.idleTimer);
    clearTimeout(pending.timeoutTimer);
    pending.resolve(pending.parts.join(''));
  }

  _onClose() {
    if (this.pending) {
      const pending = this.pending;
      this.pending = null;
      clearTimeout(pending.idleTimer);
      clearTimeout(pending.timeoutTimer);
      pending.reject(new Error('RCON 连接已关闭'));
    }
  }

  _onError(error) {
    if (this.pending) {
      const pending = this.pending;
      this.pending = null;
      clearTimeout(pending.idleTimer);
      clearTimeout(pending.timeoutTimer);
      pending.reject(error);
    }
  }

  send(command) {
    if (!this.socket || this.socket.destroyed) return Promise.reject(new Error('RCON 未连接'));
    if (this.pending) return Promise.reject(new Error('RCON 客户端同一时间只允许一个请求'));
    const id = this.nextId++;
    return new Promise((resolve, reject) => {
      const pending = { id, parts: [], resolve, reject, idleTimer: null, timeoutTimer: null };
      this.pending = pending;
      pending.timeoutTimer = setTimeout(() => {
        if (this.pending !== pending) return;
        this.pending = null;
        clearTimeout(pending.idleTimer);
        reject(new Error(`RCON 请求超时：${String(command).slice(0, 80)}`));
      }, this.requestTimeoutMs);
      this.socket.write(encodeRconPacket(id, RCON_PACKET_TYPE.COMMAND, command));
    });
  }

  close() {
    if (this.pending) this._finishPending();
    if (this.socket) {
      this.socket.removeAllListeners('close');
      this.socket.destroy();
    }
    this.socket = null;
    this.authenticated = false;
  }
}

export function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

export async function waitForRcon({ host = '127.0.0.1', port, password, timeoutMs = 180000, pollMs = 500, isAlive = () => true }) {
  assertLoopback(host);
  const deadline = Date.now() + timeoutMs;
  let lastError = null;
  while (Date.now() < deadline) {
    if (!isAlive()) throw new Error(`等待 RCON 期间测试服务端进程已退出：${lastError?.message ?? '无连接'}`);
    let client = null;
    try {
      client = new RconClient({ host, port, password, connectTimeoutMs: 1500, requestTimeoutMs: 4000 });
      await client.connect();
      return client;
    } catch (error) {
      lastError = error;
      try { client?.close(); } catch { /* ignore */ }
      await sleep(pollMs);
    }
  }
  throw new Error(`等待本地 RCON ${host}:${port} 超时（${timeoutMs} ms）：${lastError?.message ?? '未知错误'}`);
}
