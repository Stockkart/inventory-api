package com.inventory.app.worker;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * One Stockkart Team app session per account (team-app-fixes R7.1, R7.2) through the real sign-in
 * and the real interceptor chain: a second Team-app sign-in ends the first phone's session with
 * the reason {@code SIGNED_IN_ELSEWHERE}; a web session of the same account is untouched. See
 * {@link WorkerAppItSupport}.
 */
@EnabledIfSystemProperty(named = WorkerAppItSupport.MONGO_PROPERTY, matches = ".+")
class WorkerAppSessionIT extends WorkerAppItSupport {

  @Test
  void aSecondPhoneSignInEndsTheFirstPhonesSessionButNotTheWebOne() throws Exception {
    ShopFixture shop = newShop("Vikram Shah", "Shah Stores");
    Session firstPhone = activeWorker(shop, "Sunita Devi", "9876500081");
    Session browser = login(firstPhone, "web");

    Session secondPhone = login(firstPhone, "worker-app");

    mvc.perform(asUser(get(WORKER + "/me"), firstPhone))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.error").value("You signed in on another phone."))
        .andExpect(jsonPath("$.data.code").value("SIGNED_IN_ELSEWHERE"))
        .andExpect(jsonPath("$.data.details.reason").value("SIGNED_IN_ELSEWHERE"));
    mvc.perform(asUser(get(WORKER + "/me"), secondPhone)).andExpect(status().isOk());
    mvc.perform(asUser(get(WORKER + "/me"), browser)).andExpect(status().isOk());
  }

  @Test
  void aWebSignInEndsNoPhoneSession() throws Exception {
    ShopFixture shop = newShop("Asha Rao", "Rao Stores");
    Session phone = activeWorker(shop, "Ravi Kumar", "9876500082");

    login(phone, "web");

    mvc.perform(asUser(get(WORKER + "/me"), phone)).andExpect(status().isOk());
  }
}
