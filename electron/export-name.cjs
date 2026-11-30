'use strict';
const path = require('node:path');

// The suggested name in a native save dialog comes from scraped manga and
// chapter titles. It has to be a legal file name on all three systems: Windows
// rejects < > : " / \ | ? *, control characters, names ending in a dot or space
// and the reserved device names (CON, NUL, COM1, ... with or without an
// extension); macOS and Linux reject only "/" and NUL.
const RESERVED = /^(con|prn|aux|nul|conin\$|conout\$|com[0-9¹²³]|lpt[0-9¹²³])(\..*)?$/i;

function exportFileName(title, extension, fallback = 'Nyora chapter') {
  if (!/^[a-z0-9]{1,8}$/.test(extension)) throw new Error('Invalid export extension');
  const clean = value => Array.from(String(value ?? '')
    .replace(/[<>:"/\\|?*\u0000-\u001f\u007f-\u009f\u2028\u2029]/g, '_')
    .replace(/\s+/g, ' ').trim().replace(/[. ]+$/, ''))
    // Whole code points only: a cut surrogate pair is not a valid file name.
    .slice(0, 150).join('').replace(/[. ]+$/, '');
  let stem = clean(title) || clean(fallback) || 'Nyora';
  if (RESERVED.test(stem)) stem = `_${stem}`;
  return `${stem}.${extension}`;
}

// GTK and some portal save dialogs return exactly what was typed; they never
// append the filter's extension, so "Chapter 1" would save without ".cbz".
// Both archive extensions name the same stored ZIP, so a typed ".zip" is kept.
function withExtension(file, extension, accepted = [extension]) {
  return accepted.includes(path.extname(file).slice(1).toLowerCase()) ? file : `${file}.${extension}`;
}

module.exports = { exportFileName, withExtension };
