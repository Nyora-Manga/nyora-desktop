// The desktop's implementation of nyora-web's web/core/platform.js extension points. The frontend
// build resolves every shared import of core/platform.js to this file; it must export the same names.
export const platform = {
  id: 'desktop',
};

export default platform;
