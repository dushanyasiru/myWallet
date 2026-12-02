'use strict';
// Vercel serverless function: every /api/* request is rewritten to this file (see vercel.json).
const { createApp } = require('../lib/app');

let app;
module.exports = async (req, res) => {
  try {
    app = app || createApp(process.env);
    await app.handle(req, res);
  } catch (e) {
    console.error(e);
    res.statusCode = 500;
    res.setHeader('Content-Type', 'application/json');
    res.end(JSON.stringify({ error: 'Something went wrong. Please try again.' }));
  }
};

// big CSV imports are fine, but keep Vercel from rewriting the body
module.exports.config = { api: { bodyParser: false } };
