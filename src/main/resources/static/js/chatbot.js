/**
 * chatbot.js - Liga de Béisbol de Cartagena
 * Lógica del chatbot flotante con Spring AI (Anthropic/Claude)
 */
(function () {
  'use strict';

  // ── Elementos del DOM ──────────────────────────────────────────
  const toggle       = document.getElementById('chatbot-toggle');
  const window_      = document.getElementById('chatbot-window');
  const iconOpen     = document.getElementById('chatbot-icon-open');
  const iconClose    = document.getElementById('chatbot-icon-close');
  const badge        = document.getElementById('chatbot-badge');
  const messages     = document.getElementById('chatbot-messages');
  const input        = document.getElementById('chatbot-input');
  const sendBtn      = document.getElementById('chatbot-send');
  const closeBtn     = document.getElementById('chatbot-close');
  const clearBtn     = document.getElementById('chatbot-clear');
  const suggestions  = document.querySelectorAll('.suggestion-btn');

  // CSRF
  const csrfToken    = document.getElementById('csrf-token')?.value;
  const csrfHeader   = document.getElementById('csrf-header')?.value;

  // ── Estado ────────────────────────────────────────────────────
  let isOpen    = false;
  let isLoading = false;
  let history   = [];   // [{role, content}] para mantener contexto
  let unread    = 0;

  // ── Abrir / cerrar ────────────────────────────────────────────
  toggle.addEventListener('click', () => {
    isOpen = !isOpen;
    window_.classList.toggle('open', isOpen);
    iconOpen.style.display  = isOpen ? 'none'   : 'block';
    iconClose.style.display = isOpen ? 'block'  : 'none';
    if (isOpen) {
      unread = 0;
      badge.style.display = 'none';
      setTimeout(() => input.focus(), 200);
      scrollToBottom();
    }
  });

  closeBtn.addEventListener('click', () => toggle.click());

  // ── Limpiar conversación ──────────────────────────────────────
  clearBtn.addEventListener('click', () => {
    history = [];
    // Conservar solo el mensaje de bienvenida
    const welcome = messages.querySelector('.chat-msg.bot');
    messages.innerHTML = '';
    if (welcome) messages.appendChild(welcome);
    showSuggestions(true);
  });

  // ── Sugerencias rápidas ───────────────────────────────────────
  suggestions.forEach(btn => {
    btn.addEventListener('click', () => {
      const msg = btn.dataset.msg;
      if (msg) sendMessage(msg);
      showSuggestions(false);
    });
  });

  function showSuggestions(show) {
    const container = document.getElementById('chatbot-suggestions');
    if (container) container.style.display = show ? 'flex' : 'none';
  }

  // ── Input: habilitar botón y auto-resize ──────────────────────
  input.addEventListener('input', () => {
    sendBtn.disabled = input.value.trim().length === 0 || isLoading;
    // Auto-resize textarea
    input.style.height = 'auto';
    input.style.height = Math.min(input.scrollHeight, 100) + 'px';
  });

  input.addEventListener('keydown', (e) => {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault();
      if (!sendBtn.disabled) sendMessage(input.value.trim());
    }
  });

  sendBtn.addEventListener('click', () => {
    if (!sendBtn.disabled) sendMessage(input.value.trim());
  });

  // ── Enviar mensaje ────────────────────────────────────────────
  async function sendMessage(text) {
    if (!text || isLoading) return;

    // Ocultar sugerencias al primer mensaje
    showSuggestions(false);

    // Mostrar mensaje del usuario
    appendMessage('user', text);
    history.push({ role: 'user', content: text });

    // Limpiar input
    input.value = '';
    input.style.height = 'auto';
    sendBtn.disabled = true;
    isLoading = true;

    // Mostrar indicador de escritura
    const typingEl = appendTyping();

    try {
      const headers = {
        'Content-Type': 'application/json'
      };
      if (csrfHeader && csrfToken) {
        headers[csrfHeader] = csrfToken;
      }

      const res = await fetch('/api/chatbot/mensaje', {
        method: 'POST',
        headers,
        body: JSON.stringify({
          message: text,
          history: history.slice(0, -1) // historial sin el mensaje actual
        })
      });

      typingEl.remove();

      if (!res.ok) {
        if (res.status === 401 || res.status === 403) {
          appendMessage('bot', '🔐 Necesitas iniciar sesión para usar el chat. Por favor <a href="/login" style="color:#f5a623">inicia sesión</a>.');
        } else {
          appendMessage('bot', '⚾ Ocurrió un error al procesar tu mensaje. Por favor intenta de nuevo.');
        }
        return;
      }

      const data = await res.json();
      const respuesta = data.response || 'No se pudo obtener respuesta.';
      appendMessage('bot', respuesta);
      history.push({ role: 'assistant', content: respuesta });

      // Badge si el chat está cerrado
      if (!isOpen) {
        unread++;
        badge.textContent = unread;
        badge.style.display = 'flex';
      }

    } catch (err) {
      typingEl.remove();
      appendMessage('bot', '⚾ No se pudo conectar con el asistente. Verifica tu conexión e intenta de nuevo.');
    } finally {
      isLoading = false;
      sendBtn.disabled = input.value.trim().length === 0;
    }
  }

  // ── Agregar burbuja de mensaje ────────────────────────────────
  function appendMessage(role, content) {
    const div = document.createElement('div');
    div.className = `chat-msg ${role}`;

    const bubble = document.createElement('div');
    bubble.className = 'chat-bubble';

    // Permitir HTML básico en respuestas del bot (para links, bold, etc.)
    if (role === 'bot') {
      bubble.innerHTML = formatText(content);
    } else {
      bubble.textContent = content;
    }

    const time = document.createElement('span');
    time.className = 'chat-time';
    time.textContent = getTime();

    div.appendChild(bubble);
    div.appendChild(time);
    messages.appendChild(div);
    scrollToBottom();
    return div;
  }

  // ── Indicador de escritura ────────────────────────────────────
  function appendTyping() {
    const div = document.createElement('div');
    div.className = 'chat-msg bot typing';
    div.innerHTML = `<div class="chat-bubble">
      <span class="dot"></span>
      <span class="dot"></span>
      <span class="dot"></span>
    </div>`;
    messages.appendChild(div);
    scrollToBottom();
    return div;
  }

  // ── Utilidades ────────────────────────────────────────────────
  function scrollToBottom() {
    requestAnimationFrame(() => {
      messages.scrollTop = messages.scrollHeight;
    });
  }

  function getTime() {
    return new Date().toLocaleTimeString('es-CO', {
      hour: '2-digit', minute: '2-digit'
    });
  }

  function formatText(text) {
    return text
      .replace(/\*\*(.*?)\*\*/g, '<strong>$1</strong>')   // **negrita**
      .replace(/\*(.*?)\*/g, '<em>$1</em>')               // *cursiva*
      .replace(/\n/g, '<br>');                             // saltos de línea
  }

})();
